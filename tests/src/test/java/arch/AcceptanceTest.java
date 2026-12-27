package arch;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.*;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;

class AcceptanceTest {
  static Spec spike() {
    return Spec.basic(42, 150, "Меридіан");
  }

  Survey.Grid example() {
    var g = new Survey.Grid(-16, -16, 32);
    Arrays.fill(g.biomes, "forest");
    for (int z = 6; z < 22; z++)
      for (int x = 5; x < 20; x++) {
        int p = z * 32 + x;
        g.colors[p] = 5;
        g.safe.set(p);
        g.y[p] = 67;
      }
    return g;
  }

  @Test
  void geography() throws Exception {
    var g = example();
    var u = UUID.randomUUID();
    var s = g.find(u, Survey.WATER, 42, "f", 100).getFirst();
    assertEquals(240, s.area());
    assertEquals(s, Survey.decode(s.encode()));
    assertEquals("forest", s.type());
    assertEquals(96 * 96, Survey.pixels(s.chart(), false).length);
    assertTrue(s.contains(s.sx(), s.sz()));
    assertFalse(s.contains(-12, -10));
    assertNotEquals(s.id(), g.find(u, Survey.LAVA, 42, "f", 100).getFirst().id());
    assertNotEquals(s.id(), g.find(UUID.randomUUID(), Survey.WATER, 42, "f", 100).getFirst().id());
    assertTrue(g.find(u, Survey.WATER, 42, "f", 250).isEmpty());
    g.safe.clear();
    assertTrue(g.find(u, Survey.WATER, 42, "f", 100).isEmpty());
  }

  @Test
  void rejectMainland() throws Exception {
    for (int d : new int[] {0, 1}) {
      var g = example();
      for (int x = 0; x < 5; x++) g.colors[(6 - d * (5 - x)) * 32 + x] = 1;
      assertTrue(g.find(UUID.randomUUID(), Survey.WATER, 42, "f", 64).isEmpty());
    }
  }

  @Test
  void protocol() {
    var raw = Wire.request("HELLO").bytes();
    raw[0] = '1';
    assertThrows(IllegalArgumentException.class, () -> Wire.decode(raw));
  }

  @Test
  void wireBoundaries() {
    var msg = new Wire(UUID.randomUUID(), "MENU_PAGE", Collections.nCopies(40, "Остров"));
    assertEquals(msg, Wire.decode(msg.bytes()));
    assertThrows(IllegalArgumentException.class, () -> Wire.decode(new byte[Wire.MAX + 1]));
    assertThrows(IllegalArgumentException.class, () -> Wire.request("MENU_ACTION", "a\nb").bytes());
    byte[] excess =
        (new String(msg.bytes(), java.nio.charset.StandardCharsets.UTF_8) + "\textra")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    assertThrows(IllegalArgumentException.class, () -> Wire.decode(excess));
    byte[] malformed = msg.bytes();
    malformed[malformed.length - 1] = (byte) 0xff;
    assertThrows(IllegalArgumentException.class, () -> Wire.decode(malformed));
  }

  @Test
  void time() {
    assertEquals(150, Spec.limit(35999, 10, 50));
    assertEquals(300, Spec.limit(36000, 10, 50));
    assertEquals(500, Spec.limit(180000, 10, 50));
    assertEquals(
        Instant.parse("2024-02-29T13:15:00Z"), Spec.next(Instant.parse("2023-08-31T13:15:00Z")));
    assertEquals(
        Instant.parse("2025-02-28T13:15:00Z"), Spec.next(Instant.parse("2024-08-31T13:15:00Z")));
  }

  @Test
  void validation() {
    Spec s = spike();
    assertEquals(s, Spec.read(s.encode()));
    for (String bad :
        List.of(
            s.encode() + "|LEGENDARY",
            s.encode().replace("RANDOM", "VOID"),
            s.encode().replace("150", "2001"),
            "../a",
            "NaN",
            "x".repeat(4096))) assertThrows(RuntimeException.class, () -> Spec.read(bad));
    for (String name : List.of("../abc", "a\n", "a|b", "%00", " ", "x".repeat(41)))
      assertThrows(IllegalArgumentException.class, () -> Spec.basic(0, 150, name));
    var w = Wire.request("CLAIM_PREPARE", s.encode(), Spec.hash(s.encode()));
    assertEquals(w, Wire.decode(w.bytes()));
    for (byte[] b : new byte[][] {{}, new byte[Wire.MAX + 1], {(byte) 255}, {0, 1, 2}})
      assertThrows(IllegalArgumentException.class, () -> Wire.decode(b));
    assertThrows(IllegalArgumentException.class, () -> Wire.request("BAD", "\tOP").bytes());
  }

  @Test
  void photos() throws Exception {
    BufferedImage image = new BufferedImage(330, 260, BufferedImage.TYPE_INT_RGB);
    byte[] raw = Pictures.encode(image, false, 1);
    var up = new Pictures.Upload(raw.length, Spec.hash(raw));
    String encoded = Base64.getEncoder().encodeToString(raw);
    assertThrows(IllegalArgumentException.class, () -> up.add(1, encoded));
    assertArrayEquals(raw, up.add(0, encoded));
    assertThrows(IllegalArgumentException.class, () -> up.add(0, encoded));
    assertThrows(IllegalArgumentException.class, () -> new Pictures.Upload(Integer.MAX_VALUE, "x"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new Pictures.Upload(raw.length, Spec.hash("x")).add(0, encoded));
    assertThrows(IOException.class, () -> Pictures.decode(new byte[64]));
    assertThrows(
        IOException.class,
        () -> Pictures.decode(Pictures.encode(new BufferedImage(9000, 2, 1), false, 1)));
    assertEquals(330, Pictures.decode(raw).getWidth());
  }

  @Test
  void passports() throws Exception {
    var data =
        new Passport.Data(
            "Загублені береги Північного архіпелагу",
            "Мандрівник",
            UUID.randomUUID().toString(),
            "2026-06-15",
            "COMPASS",
            "150 • HILLS • COMMON",
            "За горизонтом",
            spike(),
            true);
    Path dir = Path.of("build", "cards");
    Files.createDirectories(dir);
    for (var style : Passport.Style.values())
      for (int k = 0; k < 5; k++) {
        var layout =
            new Passport.Layout(
                style, Passport.Edition.values()[k], k, 1, .5, 0x369caa, true, false, true, false);
        var card = Passport.render(data, layout, null, null);
        for (boolean jpg : List.of(false, true)) {
          byte[] bytes = Pictures.encode(card, jpg, .94f);
          var decoded = Pictures.decode(bytes);
          assertEquals(Passport.SIZES[k][0], decoded.getWidth());
          assertEquals(Passport.SIZES[k][1], decoded.getHeight());
          if (k == 0 && !jpg) Files.write(dir.resolve(style + ".png"), bytes);
        }
      }
  }
}
