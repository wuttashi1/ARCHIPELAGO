package arch.server;

import static org.junit.jupiter.api.Assertions.*;

import arch.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class RecoveryTest {
  @TempDir Path temp;
  final UUID owner = UUID.randomUUID(), visitor = UUID.randomUUID();

  Ocean.Island make(int x) {
    var bits = new BitSet(256);
    bits.set(0, 256);
    return new Ocean.Island(
        owner,
        new Survey(
            owner,
            Survey.WATER,
            42,
            "f",
            1,
            x,
            0,
            16,
            256,
            63,
            70,
            x + 5,
            67,
            5,
            "forest",
            "forest",
            "Normal",
            bits,
            "",
            ""),
        "PUBLISHED");
  }

  @Test
  void beachBuffer() {
    var island = make(-17);
    assertTrue(island.protects(-317, 0, 300));
    assertFalse(island.protects(-318, 0, 300));
    assertTrue(island.protects(-197, -240, 300));
    assertFalse(island.protects(-197, -241, 300));
    assertTrue(island.protects(298, 15, 300));
    assertFalse(island.protects(299, 15, 300));
    var other = make(-511);
    var s = other.survey;
    s.land().clear();
    s.land().set(0);
    s.land().set(15 * 16 + 15);
    s.land().set(10 * 16 + 3);
    for (int z = -303; z < 319; z++)
      for (int x = -303; x < 319; x++) {
        boolean hit =
            Math.min(
                    x * x + z * z,
                    Math.min(
                        (x - 15) * (x - 15) + (z - 15) * (z - 15),
                        (x - 3) * (x - 3) + (z - 10) * (z - 10)))
                <= 90000;
        assertEquals(hit, other.protects(x - 511, z, 300));
      }
  }

  @Test
  void restart() throws Exception {
    var ocean = new Ocean();
    String[] phases = {"FREE", "STARTER", "STARTER", "PUBLISHED"};
    UUID[] ids = new UUID[4];
    try (var db = new Ledger(temp, ocean)) {
      var user = db.player(owner);
      user.seconds = 180000;
      user.grants.add(1500);
      db.save(user);
      for (int j = 0; j < 4; j++) {
        var island = make(j * 2500);
        ids[j] = island.id;
        island.date = 400000;
        db.checkpoint(island, phases[j], j == 3 ? 9 : j, "", null, null);
        if (j == 3) db.members(island, visitor, "MEMBER:visit:break");
      }
    }
    try (var db = new Ledger(temp, ocean)) {
      assertTrue(ocean.all.get(ids[0]).free());
      assertEquals("RETIRED", ocean.all.get(ids[1]).state);
      assertEquals(ids[2], ocean.starter().id);
      var i = ocean.all.get(ids[3]);
      assertTrue(i.published());
      assertTrue(i.can(visitor, "break"));
      assertFalse(i.can(visitor, "place"));
      assertEquals(400000, db.player(owner).last);
      assertEquals(180000, db.player(owner).seconds);
      assertTrue(db.player(owner).grants.contains(1500));
    }
  }

  @Test
  void approvals() throws Exception {
    UUID req = UUID.randomUUID();
    var island = make(-500);
    var grant =
        new Ledger.Request(
            req,
            owner,
            "Player",
            island.spec,
            "Integration",
            500,
            123,
            "APPROVED",
            "Test",
            "",
            System.currentTimeMillis());
    try (var db = new Ledger(temp, new Ocean())) {
      db.request(grant);
      db.save(db.player(owner));
      island.date = 1000;
      db.checkpoint(island, "PUBLISHED", 9, "", grant.change("CONSUMED", "SYSTEM", "ok"), null);
    }
    try (var db = new Ledger(temp, new Ocean())) {
      assertEquals("CONSUMED", db.requests.get(req).status());
      assertEquals(1000, db.player(owner).last);
      assertEquals(island.spec, db.requests.get(req).spec());
    }
  }

  @Test
  void protections() {
    var i = make(-200);
    Ocean ocean = new Ocean();
    ocean.register(i);
    assertTrue(i.can(owner, "place"));
    assertTrue(i.can(visitor, "visit"));
    assertFalse(i.can(visitor, "containers"));
    i.privacy = "CLOSED";
    assertFalse(i.can(visitor, "visit"));
    i.members.put(visitor, "MEMBER");
    assertTrue(i.can(visitor, "place"));
    i.members.put(visitor, "BANNED");
    assertFalse(i.can(visitor, "visit"));
    i.members.put(visitor, "ADMIN");
    assertTrue(i.can(visitor, "entities"));
    assertTrue(ocean.conflict(i.survey, null, 4));
    assertFalse(ocean.conflict(i.survey, i.id, 4));
    assertFalse(ocean.conflict(make(200).survey, i.id, 4));
  }

  @Test
  void pendingAfterCrash() throws Exception {
    var id = UUID.randomUUID();
    try (var db = new Ledger(temp, new Ocean())) {
      db.trip(owner, new Ledger.Trip(id, "PENDING", "intent", false, 2, true), null);
    }
    try (var db = new Ledger(temp, new Ocean())) {
      var t = db.journeys.get(owner);
      assertEquals("PENDING", t.status());
      assertEquals("intent", t.op());
      assertEquals(2, t.boat());
      db.trip(owner, t.change("USED", "intent", true), null);
    }
    try (var db = new Ledger(temp, new Ocean())) {
      assertTrue(db.journeys.get(owner).completed());
      assertEquals("USED", db.journeys.get(owner).status());
    }
  }

  @Test
  void moderation() throws Exception {
    var id = UUID.randomUUID();
    try (var db = new Ledger(temp, new Ocean())) {
      db.asset(
          id, owner, "FOUNDATION", new byte[16], new byte[] {1, 2, 3}, saved -> assertTrue(saved));
      var reads = new ArrayList<String>();
      db.thumb(owner, id, false, reads::add);
      db.thumb(owner, id, true, reads::add);
      db.write(() -> db.sql("UPDATE assets SET visible=1 WHERE id=?", id), null);
      db.thumb(owner, id, false, reads::add);
      for (int n = 0; n < 100 && reads.size() < 3; n++) {
        Thread.sleep(10);
        db.tick();
      }
      assertNull(db.error);
      assertEquals(List.of("", "AQID", "AQID"), reads);
    }
  }
}
