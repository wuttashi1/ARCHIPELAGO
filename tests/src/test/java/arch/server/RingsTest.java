package arch.server;

import static org.junit.jupiter.api.Assertions.*;

import arch.Spec.Box;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RingsTest {
  @TempDir Path temp;
  Box center = new Box(-150, -150, 300);
  Rings.Bounds edge = new Rings.Bounds(0, 0, 29000000);

  @Test
  void circles() throws Exception {
    Files.createDirectory(temp.resolve("region"));
    var space = new Rings.Space(temp, Set.of());
    var used = new ArrayList<>(List.of(center));
    assertEquals(1, Rings.search(center, 2000, 320, 8, used, edge, space).ring());
    int last = 1;
    for (int i = 0; i < 16; i++) {
      var site = Rings.search(center, 150, 320, 8, used, edge, space);
      if (i == 0) assertEquals(1, site.ring());
      assertTrue(site.ring() >= last);
      assertTrue(used.stream().allMatch(b -> b.gap(site.field()) >= 640));
      used.add(site.field());
      last = site.ring();
    }
    assertTrue(last > 1);
  }

  @Test
  void preserved() throws Exception {
    var dir = Files.createDirectory(temp.resolve("region"));
    var hdr = new byte[4096];
    hdr[4095] = 1;
    Files.write(dir.resolve("r.-1.-1.mca"), hdr);
    var space = new Rings.Space(temp, Set.of(Rings.Space.key(80, 80)));
    assertFalse(space.empty(center));
    assertFalse(space.empty(new Box(1200, 1200, 150)));
    assertTrue(space.empty(new Box(500, 500, 150)));
    assertThrows(
        IllegalStateException.class,
        () ->
            Rings.search(center, 150, 320, 1, List.of(center), new Rings.Bounds(0, 0, 340), space));
  }
}
