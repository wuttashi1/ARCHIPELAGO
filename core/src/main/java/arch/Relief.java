package arch;

import static java.lang.Math.*;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Portable surface from a pack-generated Overworld. Only elevations and palette indices. */
public final class Relief {
  public static final int PART = 15360;
  public static final String[] BIOMES = {
    "plains",
    "forest",
    "birch_forest",
    "taiga",
    "snowy_plains",
    "jungle",
    "desert",
    "savanna",
    "stony_shore",
    "meadow",
    "swamp",
    "badlands",
    "cherry_grove",
    "windswept_hills",
    "dark_forest",
    "river",
    // Append only. The first 16 IDs are the legacy nibble palette.
    "bamboo_jungle",
    "beach",
    "cold_ocean",
    "deep_cold_ocean",
    "deep_frozen_ocean",
    "deep_lukewarm_ocean",
    "deep_ocean",
    "eroded_badlands",
    "flower_forest",
    "frozen_ocean",
    "frozen_peaks",
    "frozen_river",
    "grove",
    "ice_spikes",
    "jagged_peaks",
    "lukewarm_ocean",
    "mangrove_swamp",
    "mushroom_fields",
    "ocean",
    "old_growth_birch_forest",
    "old_growth_pine_taiga",
    "old_growth_spruce_taiga",
    "pale_garden",
    "savanna_plateau",
    "snowy_beach",
    "snowy_slopes",
    "snowy_taiga",
    "sparse_jungle",
    "stony_peaks",
    "sunflower_plains",
    "warm_ocean",
    "windswept_forest",
    "windswept_gravelly_hills",
    "windswept_savanna",
    "wooded_badlands"
  };

  public static int grid(int n) {
    return (n + 3) / 4;
  }

  public static int bytes(int n) {
    return 2 * n * n + grid(n) * grid(n);
  }

  public static int biomeIndex(int n, int i) {
    return (i / n / 4) * grid(n) + (i % n) / 4;
  }

  private final byte[] zones;

  public static final int GRASS = 0,
      SAND = 1,
      STONE = 2,
      SNOW = 3,
      DIRT = 4,
      GRAVEL = 5,
      RED = 6,
      OAK = 7,
      BIRCH = 8,
      SPRUCE = 9,
      JUNGLE = 10,
      ACACIA = 11,
      CHERRY = 12;
  public final Spec spec;
  public final int n;
  private final byte[] height, cover;
  public final int sx, sz, minY, maxY, area;
  final String biomes, type;

  public static int biome(String id) {
    for (int i = 0; i < BIOMES.length; i++) if (BIOMES[i].equals(id)) return i;
    if (id.contains("snow") || id.contains("frozen") || id.contains("ice")) return 4;
    if (id.contains("taiga") || id.contains("grove")) return 3;
    if (id.contains("jungle")) return 5;
    if (id.contains("forest")) return 1;
    if (id.contains("savanna")) return 7;
    if (id.contains("badlands")) return 11;
    if (id.contains("beach")) return 6;
    if (id.contains("peak") || id.contains("hill")) return 13;
    return 0;
  }

  public static int mix(long seed, int x, int z) {
    long k = seed + 0x9e3779b97f4a7c15L * x + 0x632be59bd9b4e019L * z;
    k = (k ^ (k >>> 30)) * 0xbf58476d1ce4e5b9L;
    k = (k ^ (k >>> 27)) * 0x94d049bb133111ebL;
    return (int) (k ^ (k >>> 31));
  }

  public static double smooth(double t) {
    t = min(1., max(0., t));
    return t * t * (3 - 2 * t);
  }

  public static double noise(long seed, double x, double z) {
    int i = (int) floor(x), j = (int) floor(z);
    double a = smooth(x - i), b = smooth(z - j);
    return ((1 - b) * ((1 - a) * mix(seed, i, j) + a * mix(seed, i + 1, j))
            + b * ((1 - a) * mix(seed, i, j + 1) + a * mix(seed, i + 1, j + 1)))
        / 2147483648.;
  }

  // Only taper the coast. Interior heights, erosion and drainage come from local chunks.
  public Relief(Spec s, byte[] source) throws IOException {
    this(s, source, null);
  }

  public Relief(Spec s, byte[] source, BitSet reserved) throws IOException {
    this(s, source, reserved, null);
  }

  public Relief(Spec s, byte[] source, BitSet reserved, byte[] foundations) throws IOException {
    spec = s;
    n = s.size();
    if (source.length != 2 * n * n && source.length != bytes(n)) throw new IOException("Size");
    zones =
        source.length == 2 * n * n ? null : Arrays.copyOfRange(source, 2 * n * n, source.length);
    if (zones != null)
      for (byte b : zones) if ((b & 255) >= BIOMES.length) throw new IOException("Biome palette");
    height = new byte[n * n];
    cover = new byte[n * n];
    long seed = s.seed();
    for (int z = 0; z < n; z++) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      for (int x = 0; x < n; x++) {
        int i = z * n + x, h = (source[i * 2] & 255) - 32, c = source[i * 2 + 1] & 255;
        if ((c & 15) > CHERRY || h > 200) throw new IOException("Unknown cell");
        double u = (x + .5) / n, v = (z + .5) / n;
        double a = abs(u - .5),
            b = abs(v - .5),
            d = max(a, b) + .32 * min(a, b) * min(a, b) / max(.01, max(a, b));
        double f =
            noise(seed, 4 * u, 4 * v) * .064
                + noise(seed + 1, 9 * u, 9 * v) * .028
                + noise(seed + 2, 21 * u, 21 * v) * .012
                + noise(seed + 3, 49 * u, 49 * v) * .006;
        double inland = min(.462 - max(a, b), .409 - d + f);
        double apron = smooth((inland + .024) / .125);
        int level = (int) round(-12 + (h + 12) * apron);
        if (inland <= 0) level = min(level, -1);
        level = min(level, (int) floor(inland * n * .86));
        height[i] = (byte) (max(-32, level) + 32);
        cover[i] = (byte) c;
      }
    }
    if (foundations != null) {
      if (foundations.length != height.length) throw new IOException("Foundation size");
      for (int i = 0; i < height.length; i++)
        if ((foundations[i] & 255) > (height[i] & 255)) {
          height[i] = foundations[i];
          cover[i] = (byte) (cover[i] & 240);
        }
    }
    // Bound cliff gradients, including malformed client data, without smoothing whole valleys.
    for (int step : new int[] {1, -1})
      for (int count = 0; count < n * n; count++) {
        int i = step == 1 ? count : n * n - 1 - count, limit = height(i);
        if (count % n != 0) limit = min(limit, height(i - step) + 5);
        if (count >= n) limit = min(limit, height(i - step * n) + 5);
        height[i] = (byte) (limit + 32);
      }
    int lo = 999, hi = -999, dry = 0, best = -1, cost = Integer.MAX_VALUE;
    int[] counts = new int[BIOMES.length];
    for (int i = 0; i < n * n; i++) {
      int y = height(i);
      if (y < 0) continue;
      int x = i % n, z = i / n;
      dry++;
      lo = min(lo, y);
      hi = max(hi, y);
      counts[zone(i)]++;
      if (y <= 1 && kind(i) != STONE) cover[i] = (byte) ((zone(i) << 4) | SAND);
      if (y > 0
          && x > 0
          && z > 0
          && x < n - 1
          && z < n - 1
          && (reserved == null || !reserved.get(i))
          && max(
                  max(abs(height(i - 1) - y), abs(height(i + 1) - y)),
                  max(abs(height(i - n) - y), abs(height(i + n) - y)))
              <= 1) {
        int score = abs(2 * x - n) + abs(2 * z - n) + y / 2;
        if (score < cost) {
          best = i;
          cost = score;
        }
      }
    }
    if (best < 0 || dry < n * n / 20) throw new IOException("TOO_WET");
    minY = lo;
    maxY = hi;
    area = dry;
    sx = best % n;
    sz = best / n;
    List<Integer> ids = new ArrayList<>();
    for (int i = 0; i < counts.length; i++) if (counts[i] > 0) ids.add(i);
    ids.sort(Comparator.comparingInt(i -> -counts[i]));
    biomes = String.join(",", ids.stream().limit(8).map(i -> BIOMES[i]).toList());
    type =
        switch (ids.getFirst()) {
          case 1, 2, 3, 14 -> "forest";
          case 4 -> "snowy";
          case 5 -> "jungle";
          case 6, 11 -> "desert";
          case 8, 13 -> "rocky";
          default -> hi - lo > 45 ? "mountainous" : "mixed";
        };
  }

  public int height(int i) {
    return (height[i] & 255) - 32;
  }

  public int zone(int i) {
    return zones == null ? (cover[i] & 255) >>> 4 : zones[biomeIndex(n, i)] & 255;
  }

  public int kind(int i) {
    return cover[i] & 15;
  }

  public boolean tree(int i) {
    if (i % n < 2
        || i % n >= n - 2
        || i / n < 2
        || i / n >= n - 2
        || height(i) < 2
        || kind(i) < OAK
        || max(abs(i % n - sx), abs(i / n - sz)) <= 5) return false;
    int x = i % n, z = i / n;
    for (int dz = -2; dz <= 2; dz++)
      for (int dx = -2; dx <= 2; dx++) {
        int j = (z + dz) * n + x + dx;
        if (j < i && height(j) > 1 && kind(j) >= OAK) return false;
      }
    return true;
  }

  public Survey map(UUID world, long seed, String profile, int x, int z, int sea)
      throws IOException {
    BitSet bits = new BitSet(n * n);
    for (int i = 0; i < n * n; i++) if (height(i) >= 0) bits.set(i);
    byte[] thumb = new byte[32], chart = new byte[96 * 96];
    for (int j = 0; j < chart.length; j++) {
      int u = j % 96, v = j / 96, i = ((2 * v + 1) * n / 192) * n + (2 * u + 1) * n / 192;
      if (!bits.get(i)
          || i % n < n / 128 + 1
          || i % n >= n - n / 128 - 1
          || i / n < n / 128 + 1
          || i / n >= n - n / 128 - 1) continue;
      int k = (v / 6) * 16 + u / 6;
      thumb[k >>> 3] |= (byte) (1 << (k % 8));
      int t =
          switch (kind(i)) {
            case SAND -> 2;
            case STONE, GRAVEL -> 3;
            case SNOW -> 4;
            case DIRT -> 6;
            case RED -> 13;
            case GRASS -> zone(i) == 7 ? 14 : 1;
            default -> 5;
          };
      int stride = max(1, n / 128);
      int shade =
          clamp(
              4
                  + (height(i) - height(i - stride) + height(i) - height(i - n * stride))
                      * 3
                      / (2 * stride),
              0,
              7);
      chart[j] = (byte) (t * 8 + shade);
    }
    return new Survey(
        world,
        Survey.WATER,
        seed,
        profile,
        -System.currentTimeMillis(),
        x,
        z,
        n,
        area,
        sea + minY,
        sea + maxY,
        x + sx,
        sea + height(sz * n + sx) + 1,
        z + sz,
        biomes,
        type,
        maxY - minY > 70 ? "Hard" : "Normal",
        bits,
        Base64.getEncoder().encodeToString(thumb),
        Base64.getEncoder().encodeToString(pack(chart)));
  }

  public byte[] surface() {
    byte[] out = new byte[zones == null ? n * n * 2 : bytes(n)];
    if (zones != null) System.arraycopy(zones, 0, out, n * n * 2, zones.length);
    for (int i = 0; i < n * n; i++) {
      out[2 * i] = height[i];
      out[2 * i + 1] = (byte) ((zone(i) << 4) | (kind(i) >= OAK && !tree(i) ? GRASS : kind(i)));
    }
    return out;
  }

  public static Spec identity(Spec s, byte[] compressed) {
    return Spec.basic(s.seed(), s.size(), s.name())
        .withId(
            UUID.nameUUIDFromBytes(
                ("surface2/" + Spec.hash(compressed))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  /** Absolute source coordinates are part of the approval, never destination coordinates. */
  public record Origin(int x, int z) {
    public Origin {
      if (Math.abs((long) x) > 29_990_000 || Math.abs((long) z) > 29_990_000)
        throw new IllegalArgumentException("Origin");
    }

    public Spec generation(Spec s, String profile, String digest) {
      if (!Set.of("base", "dnt").contains(profile) || !digest.matches("[0-9a-f]{64}"))
        throw new IllegalArgumentException("Profile");
      String key =
          "fabric5/"
              + Packs.PROFILE.fingerprint()
              + "/"
              + profile
              + "/"
              + s.seed()
              + "/"
              + s.size()
              + "/"
              + x
              + "/"
              + z
              + "/"
              + digest;
      return Spec.basic(s.seed(), s.size(), s.name())
          .withId(UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    public Spec identity(Spec s, byte[] compressed) {
      String key =
          "surface3/" + s.seed() + "/" + s.size() + "/" + x + "/" + z + "/" + Spec.hash(compressed);
      return Spec.basic(s.seed(), s.size(), s.name())
          .withId(UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
  }

  public static byte[] pack(byte[] raw) throws IOException {
    var out = new ByteArrayOutputStream();
    try (var def = new DeflaterOutputStream(out)) {
      def.write(raw);
    }
    return out.toByteArray();
  }

  public static int bound(int n) {
    if (!Spec.SIZES.contains(n)) throw new IllegalArgumentException();
    return bytes(n) + 16384;
  }

  public static byte[] unpack(int n, byte[] data) throws IOException {
    if (data.length > bound(n)) throw new IOException("Size");
    Inflater f = new Inflater();
    try {
      f.setInput(data);
      byte[] raw = new byte[bytes(n)];
      int count = f.inflate(raw);
      if ((count != raw.length && count != 2 * n * n) || !f.finished() || f.getRemaining() != 0)
        throw new IOException("Length");
      return count == raw.length ? raw : Arrays.copyOf(raw, count);
    } catch (DataFormatException e) {
      throw new IOException(e);
    } finally {
      f.end();
    }
  }
}
