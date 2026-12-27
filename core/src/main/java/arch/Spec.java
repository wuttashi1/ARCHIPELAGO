package arch;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

public record Spec(
    UUID id,
    String name,
    long seed,
    int size,
    Profile profile,
    Region region,
    int land,
    int rough,
    int height,
    int coast,
    int rivers,
    int lakes,
    int trees) {
  public enum Profile {
    RANDOM,
    PLAINS,
    HILLS,
    MOUNTAINS,
    CLIFFS,
    VOLCANIC,
    TROPICAL,
    SNOWY,
    FRAGMENTED
  }

  public enum Region {
    AUTO,
    TROPICS,
    MEDITERRANEAN,
    NORTH,
    SNOW,
    AUTUMN,
    DESERT,
    SAVANNA,
    MANGROVE,
    TAIGA,
    MUSHROOM
  }

  public static final List<Integer> SIZES = List.of(150, 300, 500, 1000, 1500, 2000);
  public static final String VERSION = "1:tidal:1:1:" + hash("tidal-v1/70/20/8/2");

  public Spec {
    if (id == null
        || profile == null
        || region == null
        || !SIZES.contains(size)
        || !name.matches("[\\p{L}\\p{N} _.'’\\-]{1,40}")
        || name.isBlank()) throw new IllegalArgumentException("INVALID_SPEC");
    range(land, 20, 80);
    range(rough, 0, 100);
    range(height, 30, 150);
    range(coast, 0, 100);
    range(rivers, 0, 3);
    range(lakes, 0, 3);
    range(trees, 0, 100);
  }

  static void range(int n, int a, int b) {
    if (n < a || n > b) throw new IllegalArgumentException("INVALID_SPEC");
  }

  public static Spec basic(long seed, int size, String name) {
    return new Spec(
        UUID.randomUUID(),
        name,
        seed,
        size,
        Profile.RANDOM,
        Region.AUTO,
        50,
        50,
        100,
        50,
        1,
        1,
        45);
  }

  public Spec withId(UUID key) {
    return new Spec(
        key, name, seed, size, profile, region, land, rough, height, coast, rivers, lakes, trees);
  }

  public String encode() {
    return String.join(
        "|",
        VERSION,
        id.toString(),
        name,
        "" + seed,
        "" + size,
        profile.name(),
        region.name(),
        land + "," + rough + "," + height + "," + coast + "," + rivers + "," + lakes + "," + trees);
  }

  public static Spec read(String raw) {
    if (raw.length() > 384) throw new IllegalArgumentException();
    var a = raw.split("\\|", -1);
    var v = Arrays.stream(a[7].split(",")).mapToInt(Integer::parseInt).toArray();
    Spec s =
        new Spec(
            UUID.fromString(a[1]),
            a[2],
            Long.parseLong(a[3]),
            Integer.parseInt(a[4]),
            Profile.valueOf(a[5]),
            Region.valueOf(a[6]),
            v[0],
            v[1],
            v[2],
            v[3],
            v[4],
            v[5],
            v[6]);
    if (!s.encode().equals(raw)) throw new IllegalArgumentException("INVALID_SPEC");
    return s;
  }

  public static String hash(String s) {
    return hash(s.getBytes(StandardCharsets.UTF_8));
  }

  public static String hash(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(e);
    }
  }

  public static Instant next(Instant last) {
    return last.atZone(ZoneOffset.UTC).plusMonths(6).toInstant();
  }

  public static int limit(long seconds, long medium, long large) {
    return seconds >= large * 3600 ? 500 : seconds >= medium * 3600 ? 300 : 150;
  }

  public record Box(int x, int z, int size) {
    public Box {
      if (Math.abs((long) x) > 29999000
          || Math.abs((long) z) > 29999000
          || size <= 0
          || size > 2600
          || x + size > 29999000
          || z + size > 29999000) throw new IllegalArgumentException();
    }

    public boolean has(int px, int pz) {
      return px >= x && pz >= z && px < x + size && pz < z + size;
    }

    public Box protect() {
      return new Box(x - 300, z - 300, size + 600);
    }

    public double gap(Box b) {
      return Math.hypot(
          Math.max(0, Math.max(x - b.x - b.size, b.x - x - size)),
          Math.max(0, Math.max(z - b.z - b.size, b.z - z - size)));
    }

    public boolean safe(Collection<Box> all) {
      double d = Double.MAX_VALUE;
      for (Box b : all) {
        d = Math.min(d, gap(b));
        if (d < 1000 || protect().gap(b.protect()) == 0) return false;
      }
      return d <= 2000;
    }

    public Box nearby(Random r, int n) {
      double a = 2 * Math.PI * r.nextDouble(), distance = 1001 + r.nextInt(998);
      double dx = Math.cos(a), dz = Math.sin(a);
      return new Box(
          x + (int) Math.round(dx * distance) + (dx < 0 ? -n : size),
          z + (int) Math.round(dz * distance) + (dz < 0 ? -n : size),
          n);
    }
  }
}
