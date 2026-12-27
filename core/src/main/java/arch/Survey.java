package arch;

import static java.lang.Math.*;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Immutable discovery result. Only the shaded chart and public summary cross the network. */
public record Survey(
    UUID world,
    String dimension,
    long seed,
    String fingerprint,
    long revision,
    int x,
    int z,
    int span,
    int area,
    int minY,
    int maxY,
    int sx,
    int sy,
    int sz,
    String biomes,
    String type,
    String difficulty,
    BitSet land,
    String thumbnail,
    String chart) {
  public static final String WATER = "minecraft:overworld", LAVA = "minecraft:the_nether";
  public static final int LOD = 96;

  public boolean nether() {
    return dimension.equals(LAVA);
  }

  public String key() {
    return world + "/" + dimension + "/" + sx + "/" + sz;
  }

  public UUID id() {
    return UUID.nameUUIDFromBytes(key().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  public boolean contains(int px, int pz) {
    return px >= x
        && px < x + span
        && pz >= z
        && pz < z + span
        && land.get((pz - z) * span + px - x);
  }

  public boolean near(int px, int pz, int r) {
    if (r < 0 || px < x - r || pz < z - r || px >= x + span + r || pz >= z + span + r) return false;
    if (contains(px, pz)) return true;
    for (int j = max(0, pz - z - r); j <= min(span - 1, pz - z + r); j++) {
      int dz = j - (pz - z), reach = (int) sqrt(r * r - dz * dz);
      int a = max(0, px - x - reach), b = min(span - 1, px - x + reach);
      if (a > b) continue;
      int bit = land.nextSetBit(j * span + a);
      if (bit >= 0 && bit <= j * span + b) return true;
    }
    return false;
  }

  // Two vertical sweeps. Every nearest land cell contributes its horizontal circle chord.
  public BitSet shore(int radius) {
    if (radius < 0 || radius > 600) throw new IllegalArgumentException();
    int width = span + 2 * radius;
    BitSet zone = new BitSet(width * width);
    int[] reach = new int[radius + 1], last = new int[span];
    for (int k = 0; k <= radius; k++) reach[k] = (int) sqrt(radius * radius - k * k);
    for (int dir : new int[] {1, -1}) {
      Arrays.fill(last, -width - 1);
      for (int row = 0; row < span + radius; row++) {
        int v = dir == 1 ? row : span - 1 - row, line = (v + radius) * width;
        int start = -1, end = -1;
        for (int u = 0; u < span; u++) {
          if (row < span && land.get(v * span + u)) last[u] = row;
          int dz = row - last[u];
          if (dz > radius) continue;
          int a = u + radius - reach[dz], b = u + radius + reach[dz] + 1;
          if (start >= 0 && a > end) {
            zone.set(line + start, line + end);
            start = -1;
          }
          start = start < 0 ? a : min(start, a);
          end = max(end, b);
        }
        if (start >= 0) zone.set(line + start, line + end);
      }
    }
    return zone;
  }

  public int tier() {
    return Spec.SIZES.stream().filter(n -> span <= n).findFirst().orElse(2000);
  }

  public Spec spec() {
    return new Spec(
        id(),
        "Isle " + id().toString().substring(0, 6),
        0,
        tier(),
        Spec.Profile.RANDOM,
        Spec.Region.AUTO,
        50,
        50,
        100,
        50,
        0,
        0,
        0);
  }

  public String size() {
    return tier() == 150 ? "Small" : tier() == 300 ? "Medium" : tier() == 500 ? "Large" : "Huge";
  }

  public byte[] encode() throws IOException {
    var buf = new ByteArrayOutputStream();
    try (var out = new DataOutputStream(new DeflaterOutputStream(buf))) {
      out.writeUTF(world.toString());
      out.writeUTF(dimension);
      out.writeLong(seed);
      out.writeUTF(fingerprint);
      out.writeLong(revision);
      for (int v : new int[] {x, z, span, area, minY, maxY, sx, sy, sz}) out.writeInt(v);
      for (var v : List.of(biomes, type, difficulty, thumbnail, chart)) out.writeUTF(v);
      out.write(land.toByteArray());
    }
    return buf.toByteArray();
  }

  public static Survey decode(byte[] raw) throws IOException {
    try (var in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(raw)))) {
      UUID w = UUID.fromString(in.readUTF());
      String d = in.readUTF();
      long seed = in.readLong();
      String f = in.readUTF();
      long rev = in.readLong();
      int x = in.readInt(),
          z = in.readInt(),
          n = in.readInt(),
          a = in.readInt(),
          lo = in.readInt(),
          hi = in.readInt(),
          sx = in.readInt(),
          sy = in.readInt(),
          sz = in.readInt();
      String b = in.readUTF(),
          type = in.readUTF(),
          diff = in.readUTF(),
          thumb = in.readUTF(),
          chart = in.readUTF();
      if (n < 1 || n > 2000) throw new IOException("Invalid survey");
      var bits = BitSet.valueOf(in.readNBytes((n * n + 7) / 8));
      if (bits.cardinality() != a || in.read() != -1) throw new IOException("Invalid island area");
      return new Survey(
          w, d, seed, f, rev, x, z, n, a, lo, hi, sx, sy, sz, b, type, diff, bits, thumb, chart);
    }
  }

  // Palette index 0 is open sea. Low three bits encode local hill shade.
  static final int[] COLORS = {
    0x12445c, 0x679749, 0xe5cc8d, 0x86867e, 0xe6f4f4, 0x305b3e, 0x956039, 0x903d35, 0x514950,
    0x882442, 0x208784, 0x65443f, 0x426c8c, 0xb35e37, 0x7d8f56, 0xdfefbc
  };

  public static byte[] samples(String chart) throws IOException {
    byte[] map;
    try (var stream =
        new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(chart)))) {
      map = stream.readNBytes(LOD * LOD + 1);
    }
    if (map.length != LOD * LOD) throw new IOException("Invalid chart");
    for (byte sample : map)
      if ((sample & 255) >> 3 >= COLORS.length) throw new IOException("Invalid terrain");
    return map;
  }

  public static int[] pixels(String chart, boolean lava) throws IOException {
    byte[] map = samples(chart);
    int[] out = new int[map.length];
    for (int i = 0; i < map.length; i++) {
      int p = map[i] & 255, idx = p >> 3;
      int c = idx == 0 && lava ? 0xbf471b : COLORS[idx];
      double k = .62 + (p & 7) * .105;
      out[i] =
          0xff000000
              | (min(255, (int) ((c >> 16) * k)) << 16)
              | (min(255, (int) (((c >> 8) & 255) * k)) << 8)
              | min(255, (int) ((c & 255) * k));
    }
    return out;
  }

  public static final class Grid {
    public final int x, z, n;
    public final short[] y;
    public final byte[] colors;
    public final BitSet safe = new BitSet();
    public final String[] biomes;

    public Grid(int x, int z, int n) {
      if (n < 16 || n > 2048 || n % 16 != 0) throw new IllegalArgumentException();
      this.x = x;
      this.z = z;
      this.n = n;
      y = new short[n * n];
      colors = new byte[n * n];
      biomes = new String[n * n / 16];
    }

    public List<Survey> find(UUID world, String dim, long seed, String fingerprint, int minimum)
        throws IOException {
      var result = new ArrayList<Survey>();
      var seen = new BitSet(n * n);
      int[] queue = new int[n * n];
      for (int start = 0; start < n * n && result.size() < 256; start++) {
        if (colors[start] == 0 || seen.get(start)) continue;
        int tail = 1, x1 = n, z1 = n, x2 = -1, z2 = -1, lo = 999, hi = -999;
        boolean edge = false;
        queue[0] = start;
        seen.set(start);
        for (int h = 0; h < tail; h++) {
          if ((h & 8191) == 0 && Thread.currentThread().isInterrupted())
            throw new InterruptedIOException();
          int p = queue[h], a = p % n, b = p / n;
          x1 = min(x1, a);
          x2 = max(x2, a);
          z1 = min(z1, b);
          z2 = max(z2, b);
          lo = min(lo, y[p]);
          hi = max(hi, y[p]);
          if (a == 0 || a == n - 1 || b == 0 || b == n - 1) edge = true;
          for (int i = max(0, a - 1); i <= min(n - 1, a + 1); i++)
            for (int j = max(0, b - 1); j <= min(n - 1, b + 1); j++) {
              int q = i + j * n;
              if (colors[q] < 0) edge = true;
              if (colors[q] != 0 && !seen.get(q)) {
                queue[tail++] = q;
                seen.set(q);
              }
            }
        }
        int span = max(x2 - x1, z2 - z1) + 1;
        if (edge || span > 2000 || tail < minimum) continue;
        int left = (x1 + x2 - span + 1) / 2, top = (z1 + z2 - span + 1) / 2;
        var bits = new BitSet(span * span);
        Map<String, Integer> counts = new TreeMap<>();
        int best = -1, score = Integer.MAX_VALUE, trees = 0;
        for (int h = 0; h < tail; h++) {
          int p = queue[h], a = p % n, b = p / n;
          bits.set((b - top) * span + a - left);
          counts.merge(biomes[(b / 4) * (n / 4) + a / 4], 1, Integer::sum);
          if (colors[p] == 5) trees++;
          int dist = abs(2 * a - x1 - x2) + abs(2 * b - z1 - z2);
          if (safe.get(p)
              && dist < score
              && safe.get(p - 1)
              && safe.get(p + 1)
              && safe.get(p + n)
              && safe.get(p - n)) {
            best = p;
            score = dist;
          }
        }
        if (best == -1) continue;
        String names =
            String.join(
                ",",
                counts.keySet().stream()
                    .sorted(Comparator.comparingInt(k -> -counts.get(k)))
                    .limit(8)
                    .toList());
        String primary = names.split(",")[0];
        String type =
            dim.equals(LAVA)
                ? primary
                : primary.matches(".*(snow|ice|frozen).*")
                    ? "snowy"
                    : primary.contains("jungle")
                        ? "jungle"
                        : primary.matches(".*(desert|badlands).*")
                            ? "desert"
                            : hi - lo > 45
                                ? "mountainous"
                                : primary.matches(".*(forest|taiga).*")
                                    ? "forest"
                                    : primary.matches(".*(stony|windswept).*")
                                        ? "rocky"
                                        : primary.matches(".*(warm|beach|mangrove).*")
                                            ? "tropical"
                                            : "mixed";
        String difficulty =
            dim.equals(LAVA)
                    || hi - lo > 45
                    || tail < 500
                    || type.equals("desert")
                    || type.equals("snowy")
                ? "Hard"
                : trees > 8 && hi - lo < 24 && tail >= 1500 ? "Easy" : "Normal";
        byte[] thumb = new byte[32], chart = new byte[LOD * LOD];
        for (int v = 0; v < chart.length; v++) {
          int a = (v % LOD) * span / LOD, b = (v / LOD) * span / LOD, p = (b + top) * n + a + left;
          if (!bits.get(b * span + a)) continue;
          int idx = (v / LOD / 6) * 16 + v % LOD / 6;
          thumb[idx >> 3] |= (byte) (1 << (idx % 8));
          int shade = clamp(4 + y[p] - y[p - n] + (y[p] - y[p - 1]) / 2, 0, 7);
          chart[v] = (byte) ((colors[p] << 3) + shade);
        }
        var buf = new ByteArrayOutputStream();
        try (var zip = new DeflaterOutputStream(buf)) {
          zip.write(chart);
        }
        result.add(
            new Survey(
                world,
                dim,
                seed,
                fingerprint,
                System.currentTimeMillis(),
                x + left,
                z + top,
                span,
                tail,
                lo,
                hi,
                x + best % n,
                y[best] + 1,
                z + best / n,
                names,
                type,
                difficulty,
                bits,
                Base64.getEncoder().encodeToString(thumb),
                Base64.getEncoder().encodeToString(buf.toByteArray())));
      }
      return result;
    }
  }
}
