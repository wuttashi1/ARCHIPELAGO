package arch;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class StrataTest {
  @Test
  void allLayersAndQuartCells() throws Exception {
    var frame = new Strata();
    BitSet seen = new BitSet();
    BitSet biomes = new BitSet();
    for (int y = -64; y < 320; y++)
      for (int x = 0; x < 16; x++)
        for (int z = 0; z < 16; z++) {
          int i = Strata.index(x, y, z), j = Strata.biome(x, y, z);
          assertEquals(i, Strata.index(x - 32, y, z + 64));
          assertFalse(seen.get(i));
          seen.set(i);
          biomes.set(j);
          frame.blocks[i] = (short) (i % 12000);
          frame.zones[j] = (short) (j % 54);
        }
    assertEquals(384 * 256, seen.cardinality());
    assertEquals(96 * 16, biomes.cardinality());
    new Random(17L).nextBytes(frame.original);
    var copy = Strata.read(frame.encode(), 12000, 54);
    assertArrayEquals(frame.original, copy.original);
    assertArrayEquals(frame.blocks, copy.blocks);
    assertArrayEquals(frame.zones, copy.zones);
    assertEquals(125, Strata.side(2000));
    assertEquals(10, Strata.side(150));
  }

  @Test
  void invalidFrames() throws Exception {
    Strata frame = new Strata();
    frame.blocks[7] = 19;
    frame.zones[1] = 7;
    byte[] data = frame.encode();
    assertThrows(IOException.class, () -> Strata.read(data, 19, 8));
    assertThrows(IOException.class, () -> Strata.read(data, 20, 7));
    assertThrows(IOException.class, () -> Strata.read(Arrays.copyOf(data, data.length - 2), 20, 8));
    assertThrows(IOException.class, () -> Strata.read(new byte[Strata.LIMIT + 1], 20, 8));
  }

  @Test
  void approvalBindsOriginProfileAndPreview() {
    var spec = Spec.basic(42, 300, "Test");
    var p = new Relief.Origin(-161, 320);
    String hash = Spec.hash("preview");
    var id = p.generation(spec, "base", hash);
    assertEquals(id, p.generation(id, "base", hash));
    assertNotEquals(id, p.generation(spec, "dnt", hash));
    assertNotEquals(id, p.generation(spec, "base", Spec.hash("other")));
    assertNotEquals(id, new Relief.Origin(-160, 320).generation(spec, "base", hash));
    assertNotEquals(id, p.generation(Spec.basic(43, 300, "Test"), "base", hash));
    assertNotEquals(id, p.generation(Spec.basic(42, 500, "Test"), "base", hash));
    assertThrows(IllegalArgumentException.class, () -> p.generation(spec, "unknown", hash));
    assertThrows(IllegalArgumentException.class, () -> p.generation(spec, "base", ""));
  }
}
