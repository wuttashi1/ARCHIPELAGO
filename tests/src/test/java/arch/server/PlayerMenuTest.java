package arch.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.*;

class PlayerMenuTest {
  @Test
  void skipOnlyAffectsBuilding() {
    for (String action : List.of("break", "place", "waterBuild", "switches")) {
      assertFalse(StarterAccess.allows(action, false, Set.of()));
      assertTrue(StarterAccess.allows(action, true, Set.of()));
    }
    for (String action : List.of("containers", "transport", "entities", "fishing")) {
      assertFalse(StarterAccess.allows(action, true, Set.of()));
      assertTrue(StarterAccess.allows(action, false, Set.of(action)));
    }
    for (String action : List.of("pvp", "explosions", "fireSpread", "unknown"))
      assertFalse(StarterAccess.allows(action, true, List.of(action)));
  }

  @Test
  void threshold() {
    assertFalse(StarterAccess.earned(86399, 24));
    assertTrue(StarterAccess.earned(86400, 24));
    assertTrue(StarterAccess.earned(0, 0));
    assertFalse(StarterAccess.earned(36000, 12));
  }

  @Test
  void revokeRemovesLegacyAliases() {
    UUID id = UUID.randomUUID();
    var rows = List.of("River", "RIVER", id.toString(), "Wind");
    var once = StarterAccess.builders(rows, id, "river", true);
    assertEquals(List.of("Wind", id.toString()), once);
    assertEquals(List.of("Wind"), StarterAccess.builders(once, id, "newName", false));
    assertEquals(List.of("Wind"), StarterAccess.builders(rows, id, "river", false));
  }

  @Test
  void onlineFirstAndFilterByName() {
    var one = new PlayerMenu.Entry(UUID.randomUUID(), "Alfa", false, true);
    var two = new PlayerMenu.Entry(UUID.randomUUID(), "Zulu", true, false);
    var three = new PlayerMenu.Entry(UUID.randomUUID(), "Alpine", true, true);
    var all = List.of(one, two, three);
    assertEquals(List.of(three, two, one), PlayerMenu.select(all, new PlayerMenu.Browse("", 0, 0)));
    assertEquals(List.of(three), PlayerMenu.select(all, new PlayerMenu.Browse("AL", 1, 0)));
    assertEquals(List.of(three, one), PlayerMenu.select(all, new PlayerMenu.Browse("", 2, 0)));
    assertTrue(PlayerMenu.select(all, new PlayerMenu.Browse("nope", 0, 0)).isEmpty());
  }
}
