package arch.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class BlueprintsTest {
  @Test
  void coastalWellAndCutoff() throws Exception {
    int n = 150;
    byte[] data = new byte[arch.Relief.bytes(n)];
    for (int i = 0; i < n * n; i++) data[i * 2] = 35;
    data[2 * (75 * n + 75)] = 31;
    var field = new arch.Relief(arch.Spec.basic(42, n, "Camp"), data);
    assertTrue(StructureSurvey.suitable(field, data, 75, 75, 69));
    assertFalse(StructureSurvey.suitable(field, data, 2, 2, 69));
    data[2 * (75 * n + 75)] = 100;
    assertFalse(StructureSurvey.suitable(field, data, 75, 75, 69));
  }

  @Test
  void chunkAndResidentRoundTrip() throws Exception {
    var p = new Blueprints();
    p.add(
        new Blueprints.Part(
            32,
            -10,
            47,
            new byte[] {1, 2, 3},
            List.of(new Blueprints.Mob(32.5, -8, 47.5, "resident"))));
    p.add(new Blueprints.Part(47, 64, 32, new byte[] {4, 5}, List.of()));
    var out = new ByteArrayOutputStream();
    p.write(new DataOutputStream(out));
    byte[] b = out.toByteArray();
    var reloaded = Blueprints.read(new DataInputStream(new ByteArrayInputStream(b)), 150);
    var list = reloaded.parts.get(Rings.Space.key(2, 2));
    assertEquals(2, list.size());
    assertEquals("resident", list.getFirst().mobs().getFirst().snapshot());
    assertArrayEquals(new byte[] {1, 2, 3}, list.getFirst().template());
    assertThrows(
        IOException.class,
        () -> Blueprints.read(new DataInputStream(new ByteArrayInputStream(b)), 32));
    assertThrows(
        IOException.class,
        () ->
            Blueprints.read(
                new DataInputStream(new ByteArrayInputStream(Arrays.copyOf(b, b.length - 1))),
                150));
  }
}
