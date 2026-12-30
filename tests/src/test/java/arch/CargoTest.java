package arch;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class CargoTest {
  static Cargo sample() {
    Cargo c = new Cargo();
    c.palette.add(
        "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");
    var b = new Cargo.Building("minecraft:village_plains", new ArrayList<>());
    b.pieces().add(new Cargo.Box(14, 68, 31, 5, 4, 3, new short[60]));
    c.buildings.add(b);
    return c;
  }

  static void reject(Cargo c) {
    assertThrows(IOException.class, () -> Cargo.decode(c.encode(150), 150));
  }

  @Test
  void roundTripAndFraming() throws Exception {
    var c = sample();
    var bytes = c.encode(150);
    var out = Cargo.decode(bytes, 150);
    assertEquals(c.palette, out.palette);
    assertArrayEquals(bytes, out.encode(150));
    assertThrows(IOException.class, () -> Cargo.decode(bytes, 300));
    assertThrows(
        IOException.class, () -> Cargo.decode(Arrays.copyOf(bytes, bytes.length - 1), 150));
    assertThrows(
        IOException.class, () -> Cargo.decode(Arrays.copyOf(bytes, bytes.length + 1), 150));
    assertThrows(IOException.class, () -> Cargo.decode(new byte[Cargo.limit(150) + 1], 150));
  }

  @Test
  void locationsAndPalettes() {
    var c = sample();
    c.buildings.getFirst().pieces().getFirst().blocks()[0] = 1;
    reject(c);
    c = sample();
    c.buildings.getFirst().pieces().add(new Cargo.Box(149, 64, 3, 2, 1, 1, new short[2]));
    reject(c);
    c = sample();
    c.buildings
        .getFirst()
        .residents()
        .add(new Cargo.Resident(Double.NaN, 68, 31, "minecraft:villager", "", 0));
    reject(c);
    c = sample();
    c.buildings.getFirst().tiles().add(new Cargo.Tile(14, 72, 31, "minecraft:chests/test", 1, ""));
    reject(c);
    c = sample();
    c.palette.set(0, "minecraft:stone{}");
    reject(c);
    c = sample();
    c.buildings.getFirst().tiles().add(new Cargo.Tile(14, 68, 31, "minecraft:../a", 1, ""));
    reject(c);
  }

  @Test
  void identityBindsSurfaceAndContent() throws Exception {
    Spec s = Spec.basic(42L, 150, "Tree");
    var origin = new Relief.Origin(92, -240);
    var c = sample();
    byte[] before = c.encode(150);
    c.palette.set(0, "minecraft:stone");
    assertNotEquals(origin.identity(s, before), origin.identity(s, c.encode(150)));
    assertNotEquals(origin.identity(s, before), new Relief.Origin(91, -240).identity(s, before));
  }
}
