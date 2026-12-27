package arch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class TransferTest {
  @Test
  void coastline() throws Exception {
    for (int n = 0; n < 54; n++) {
      Atoll t = new Atoll(n, n % 3, n / 3 % 3);
      String data = t.payload();
      assertEquals(data, Atoll.verify(t.seed, t.style, t.size, data).payload());
      assertTrue(
          Wire.request("LANDING", "" + t.seed, "" + t.style, "" + t.size, data, "Тихий берег")
                  .bytes()
                  .length
              < Wire.MAX);
      Survey map = t.map(UUID.randomUUID(), 42, "x", -448, 496, 63, "deep_ocean");
      assertTrue(map.contains(-400, 544));
      assertEquals(map.sy(), t.height(48 * 96 + 48) + 64);
      for (int i = 0; i < 96 * 96; i++) {
        int x = i % 96, z = i / 96;
        int floor = 24 + (x + z) % 8, bed = t.bed(i, 63, floor);
        if (x <= 2 || z <= 2 || z >= 93 || x >= 93) assertEquals(floor, bed);
        assertTrue(bed >= floor);
        if (t.height(i) >= 0) assertEquals(63 + t.height(i), bed);
        else assertTrue(bed < 63);
      }
    }
  }

  @Test
  void tamper() {
    var t = new Atoll(80, 0, 1);
    String data = t.payload();
    assertThrows(IllegalArgumentException.class, () -> Atoll.verify(81, 0, 1, data));
    assertThrows(IllegalArgumentException.class, () -> Atoll.verify(80, 0, 1, data.substring(1)));
    assertThrows(
        IllegalArgumentException.class, () -> Atoll.verify(80, 0, 1, "!" + data.substring(1)));
    assertThrows(IllegalArgumentException.class, () -> new Atoll(0, -1, 0));
  }

  @Test
  void commons() {
    String base = UUID.randomUUID() + " ";
    Plot p = Plot.parse(base + "0,0 6,0 6,2 2,2 2,8 0,8");
    assertTrue(p.has(1, 5));
    assertTrue(p.has(6, 2));
    assertFalse(p.has(4, 4));
    assertFalse(p.has(-1, 1));
    assertEquals(p, Plot.parse(p.encode()));
    assertThrows(IllegalArgumentException.class, () -> Plot.parse(base + "0,0 5,4 1,4 3,0"));
    assertThrows(IllegalArgumentException.class, () -> Plot.parse(base + "0,0 0,1 0,2"));
  }
}
