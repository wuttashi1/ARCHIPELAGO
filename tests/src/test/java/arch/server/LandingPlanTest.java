package arch.server;

import static org.junit.jupiter.api.Assertions.*;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;

class LandingPlanTest {
  @Test
  void typedPayloads() throws Exception {
    var chest = new Cargo.Tile(1, 63, 1, "minecraft:chests/shipwreck_supply", 0, "");
    LandingPlan.checkTile("chest", chest);
    assertThrows(IOException.class, () -> LandingPlan.checkTile("spawner", chest));
    assertThrows(IOException.class, () -> LandingPlan.checkTile("decorated_pot", chest));
    assertThrows(
        IOException.class,
        () ->
            LandingPlan.checkTile(
                "vault",
                new Cargo.Tile(
                    0,
                    0,
                    0,
                    "minecraft:chests/trial_chambers/reward_ominous",
                    0,
                    "minecraft:trial_key")));
    assertThrows(
        IOException.class,
        () ->
            LandingPlan.checkTile(
                "trial_spawner", new Cargo.Tile(0, 0, 0, "unknown:normal", 0, "unknown:ominous")));
    assertThrows(
        IOException.class,
        () ->
            CargoTemplate.mob(
                new Cargo.Resident(0, 0, 0, "minecraft:command_block_minecart", "", 0), 0));
    assertThrows(
        IOException.class,
        () ->
            CargoTemplate.mob(
                new Cargo.Resident(
                    0, 0, 0, "minecraft:chest_minecart", "minecraft:chests/end_city_treasure", 0),
                0));
    for (var name :
        List.of(
            "bedrock",
            "command_block",
            "chain_command_block",
            "structure_block",
            "barrier",
            "jigsaw",
            "end_gateway")) assertTrue(LandingPlan.banned.contains(name));
  }

  @Test
  void shoreAndChunkBoundaries() throws Exception {
    int n = 150;
    byte[] raw = new byte[Relief.bytes(n)];
    for (int j = 0; j < n * n; j++) raw[j * 2] = 45;
    var r = new Relief(Spec.basic(12L, n, "Camp"), raw);
    var c = new Cargo();
    c.palette.add("minecraft:stone");
    var b = new Cargo.Building("minecraft:village_plains", new ArrayList<>());
    b.pieces().add(new Cargo.Box(14, 72, 70, 6, 3, 7, new short[126]));
    c.buildings.add(b);
    var plan = new LandingPlan(c, r, raw);
    plan.palette.add(new CargoTemplate.State(c.palette.getFirst()));
    var after = plan.compile();
    assertEquals(2, plan.plan.count);
    assertTrue(after.height(72 * n + 16) >= 9);
  }

  @Test
  void replaySavedTransfer() throws Exception {
    var fixture = System.getenv("ARCH_TEST_REPLAY");
    Assumptions.assumeTrue(fixture != null);
    try (var f = new DataInputStream(Files.newInputStream(Path.of(fixture)))) {
      Spec spec = Spec.read(f.readUTF());
      f.readInt();
      f.readInt();
      byte[] raw = Relief.unpack(spec.size(), f.readNBytes(f.readInt()));
      var c = Cargo.decode(f.readAllBytes(), spec.size());
      var p = new LandingPlan(c, new Relief(spec, raw), raw);
      for (var s : c.palette) p.palette.add(new CargoTemplate.State(s));
      var map = p.compile();
      assertTrue(p.plan.count > 0);
      System.out.println(
          "Replay compiled "
              + c.buildings.size()
              + " structures into "
              + p.plan.count
              + " templates, area "
              + map.area);
    }
  }
}
