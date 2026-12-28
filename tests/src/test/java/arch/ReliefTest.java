package arch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ReliefTest {
  @Test
  void allSizes() throws Exception {
    for (int n : Spec.SIZES) {
      byte[] raw = new byte[2 * n * n];
      // Synthetic input exercises exact dimensions and chunk boundaries without a game runtime.
      for (int i = 0; i < n * n; i++) {
        raw[2 * i] = (byte) (42 + (i % n) / 24);
        raw[2 * i + 1] = (byte) (16 + ((i % 113 == 0) ? 7 : 0));
      }
      byte[] data = Relief.pack(raw);
      assertArrayEquals(raw, Relief.unpack(n, data));
      for (int i = 0; i < data.length; i += Relief.PART) {
        var part =
            Base64.getEncoder()
                .encodeToString(
                    Arrays.copyOfRange(data, i, Math.min(data.length, i + Relief.PART)));
        assertTrue(
            Wire.request("RELIEF_PART", UUID.randomUUID().toString(), "" + i, part).bytes().length
                < Wire.MAX);
      }
      var s = Relief.identity(Spec.basic(123, n, "Sample"), data);
      assertEquals(s, Relief.identity(Spec.read(s.encode()), data));
      Relief relief = new Relief(s, raw);
      var survey = relief.map(UUID.randomUUID(), 42, "stamp", -1800, -128, 63);
      assertEquals(n, survey.span());
      assertEquals(n, survey.tier());
      assertEquals(n, survey.spec().size());
      assertEquals(survey.area(), survey.land().cardinality());
      assertEquals(survey.land(), Survey.decode(survey.encode()).land());
      assertTrue(survey.contains(survey.sx(), survey.sz()));
      assertEquals(2 * n * n, relief.surface().length);
      assertTrue(relief.area > n * n / 3);
      for (int i = 0; i < n; i++) {
        assertTrue(relief.height(i) < 0);
        assertTrue(relief.height(n * n - 1 - i) < 0);
        assertTrue(relief.height(n * i) < 0);
        assertTrue(relief.height(n * i + n - 1) < 0);
      }
      System.out.println("Terrain " + n + " area " + survey.area() + " bytes " + data.length);
    }
  }

  @Test
  void extendedPalette() throws Exception {
    int n = 150, offset = 2 * n * n;
    var spec = Spec.basic(112, n, "Bay");
    byte[] data = new byte[Relief.bytes(n)];
    for (int i = 0; i < n * n; i++) data[i * 2] = 42;
    for (int k = offset; k < data.length; k++)
      data[k] = (byte) ((k - offset) % Relief.BIOMES.length);
    byte[] decoded = Relief.unpack(n, Relief.pack(data));
    assertArrayEquals(data, decoded);
    var field = new Relief(spec, decoded);
    var saved = field.surface();
    for (int i = 0; i < n * n; i++) {
      int index = offset + Relief.biomeIndex(n, i);
      assertEquals(data[index], field.zone(i));
      assertEquals(data[index], saved[index]);
    }
    assertEquals("flower_forest", Relief.BIOMES[Relief.biome("flower_forest")]);
    data[offset] = (byte) 255;
    assertThrows(java.io.IOException.class, () -> new Relief(spec, data));
  }

  @Test
  void originBindsSeedAndCoordinates() {
    var s = Spec.basic(42, 500, "Field");
    byte[] data = {1, 2, 3};
    var a = new Relief.Origin(1238, -458);
    var approved = a.identity(s, data);
    assertEquals(approved, a.identity(approved, data));
    assertNotEquals(approved.id(), new Relief.Origin(1238, -457).identity(s, data).id());
    assertNotEquals(approved.id(), a.identity(Spec.basic(43, 500, "Field"), data).id());
    assertNotEquals(approved.id(), a.identity(Spec.basic(42, 300, "Field"), data).id());
    assertNotEquals(approved.id(), a.identity(s, new byte[] {1, 2, 4}).id());
    assertThrows(IllegalArgumentException.class, () -> new Relief.Origin(Integer.MIN_VALUE, 0));
    assertThrows(IllegalArgumentException.class, () -> new Relief.Origin(0, 30_000_000));
  }

  @Test
  void houseCannotObstructLanding() throws Exception {
    int n = 150;
    byte[] data = new byte[Relief.bytes(n)];
    for (int i = 0; i < n * n; i++) data[i * 2] = 38;
    var s = Spec.basic(42, n, "Village");
    BitSet houses = new BitSet();
    for (int z = 65; z <= 85; z++) houses.set(z * n + 65, z * n + 86);
    var field = new Relief(s, data, houses);
    assertFalse(houses.get(field.sz * n + field.sx));
    houses.set(0, n * n);
    assertThrows(java.io.IOException.class, () -> new Relief(s, data, houses));
  }

  @Test
  void badData() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> Relief.bound(151));
    byte[] data = new byte[2 * 150 * 150];
    var s = Spec.basic(42, 150, "Sample");
    assertThrows(java.io.IOException.class, () -> new Relief(s, data));
    assertThrows(
        java.io.IOException.class,
        () -> Relief.unpack(150, Relief.pack(new byte[data.length + 1])));
    data[1] = 15;
    assertThrows(java.io.IOException.class, () -> new Relief(s, data));
    assertThrows(java.io.IOException.class, () -> Relief.unpack(150, new byte[] {1, 2, 3}));
  }
}
