package arch;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** The only client-supplied structure format. No NBT, paths, commands or item stacks. */
public final class Cargo {
  public static final Set<String> MOBS =
      Set.of(
          "minecraft:item_frame",
          "minecraft:glow_item_frame",
          "minecraft:painting",
          "minecraft:villager",
          "minecraft:chest_minecart",
          "minecraft:iron_golem",
          "minecraft:cat",
          "minecraft:allay",
          "minecraft:armor_stand",
          "minecraft:vindicator",
          "minecraft:pillager",
          "minecraft:witch",
          "minecraft:bee",
          "minecraft:sheep",
          "minecraft:drowned",
          "minecraft:evoker",
          "minecraft:ravager",
          "minecraft:horse",
          "minecraft:cow",
          "minecraft:chicken",
          "minecraft:pig",
          "minecraft:camel",
          "minecraft:goat",
          "minecraft:parrot",
          "minecraft:spider",
          "minecraft:zombie",
          "minecraft:skeleton",
          "minecraft:creeper");
  public static final int LIMIT = 16 << 20, MAX_CELLS = 12_000_000, MAGIC = 0x41524334;

  public record Box(int x, int y, int z, int w, int h, int d, short[] blocks) {
    public int endX() {
      return x + w - 1;
    }

    public int endZ() {
      return z + d - 1;
    }

    public boolean contains(double a, double b, double c) {
      return a >= x && a < x + w && b >= y && b < y + h && c >= z && c < z + d;
    }

    public int index(int a, int b, int c) {
      return ((b - y) * d + (c - z)) * w + (a - x);
    }
  }

  public record Tile(int x, int y, int z, String key, long seed, String secondary) {}

  public record Resident(double x, double y, double z, String type, String variant, long seed) {}

  public record Building(String id, List<Box> pieces, List<Tile> tiles, List<Resident> residents) {
    public Building(String id, List<Box> pieces) {
      this(id, pieces, new ArrayList<>(), new ArrayList<>());
    }

    public boolean contains(double x, double y, double z) {
      for (var b : pieces) if (b.contains(x, y, z)) return true;
      return false;
    }
  }

  public final List<String> palette = new ArrayList<>();
  public final List<Building> buildings = new ArrayList<>();
  public int omitted;

  public static int limit(int n) {
    return Math.min(LIMIT, 1048576 + 4 * n * n);
  }

  public static int cells(int n) {
    return Math.min(MAX_CELLS, 600000 + 4 * n * n);
  }

  public static void check(boolean ok) throws IOException {
    if (!ok) throw new IOException("Invalid island archive");
  }

  public static boolean near(Relief r, int x, int z) {
    int n = r.n;
    for (int dz = Math.max(-300, -z); dz <= Math.min(300, n - 1 - z); dz++) {
      int reach = (int) Math.sqrt(90000 - dz * dz);
      for (int a = Math.max(0, x - reach); a <= Math.min(n - 1, x + reach); a++)
        if (r.height((z + dz) * n + a) >= 0) return true;
    }
    return false;
  }

  public byte[] encode(int n) throws IOException {
    var buf = new ByteArrayOutputStream();
    try (var f = new DataOutputStream(new DeflaterOutputStream(buf))) {
      f.writeInt(MAGIC);
      f.writeInt(n);
      f.writeInt(omitted);
      f.writeInt(palette.size());
      for (var s : palette) f.writeUTF(s);
      f.writeInt(buildings.size());
      for (var b : buildings) {
        f.writeUTF(b.id);
        f.writeInt(b.pieces.size());
        for (var a : b.pieces) {
          for (int i : new int[] {a.x, a.y, a.z, a.w, a.h, a.d}) f.writeShort(i);
          for (short id : a.blocks) f.writeShort(id);
        }
        f.writeInt(b.tiles.size());
        for (var t : b.tiles) {
          f.writeShort(t.x);
          f.writeShort(t.y);
          f.writeShort(t.z);
          f.writeUTF(t.key);
          f.writeLong(t.seed);
          f.writeUTF(t.secondary);
        }
        f.writeInt(b.residents.size());
        for (var m : b.residents) {
          f.writeDouble(m.x);
          f.writeDouble(m.y);
          f.writeDouble(m.z);
          f.writeUTF(m.type);
          f.writeUTF(m.variant);
          f.writeLong(m.seed);
        }
      }
    }
    check(buf.size() <= limit(n));
    return buf.toByteArray();
  }

  static int count(DataInputStream f, int max) throws IOException {
    int v = f.readInt();
    check(v >= 0 && v <= max);
    return v;
  }

  static String key(DataInputStream f) throws IOException {
    String s = f.readUTF();
    check(
        s.isEmpty()
            || s.length() <= 150 && s.matches("[a-z0-9_]+(:[a-z0-9_./-]+)?") && !s.contains(".."));
    return s;
  }

  public static Cargo decode(byte[] packed, int n) throws IOException {
    check(Spec.SIZES.contains(n) && packed.length <= limit(n));
    Inflater inflater = new Inflater();
    inflater.setInput(packed);
    try {
      byte[] raw = new byte[Math.min(40 << 20, 2 * cells(n) + (10 << 20))];
      int length = inflater.inflate(raw);
      check(inflater.finished() && inflater.getRemaining() == 0);
      var f = new DataInputStream(new ByteArrayInputStream(raw, 0, length));
      check(f.readInt() == MAGIC && f.readInt() == n);
      var result = new Cargo();
      result.omitted = count(f, 100000);
      int p = count(f, 8192);
      for (int i = 0; i < p; i++) {
        String state = f.readUTF();
        check(
            state.length() <= 256
                && state.matches(
                    "minecraft:[a-z0-9_]+(\\[[a-z0-9_]+=[a-z0-9_-]+(,[a-z0-9_]+=[a-z0-9_-]+){0,24}\\])?"));
        result.palette.add(state);
      }
      int builds = count(f, Math.min(768, 32 + n * n / 1500)),
          boxes = 24000,
          left = cells(n),
          tiles = 1024 + n * n / 200,
          mobs = 64 + n * n / 1800;
      long comparisons = 0;
      for (int i = 0; i < builds; i++) {
        var b = new Building(key(f), new ArrayList<>());
        result.buildings.add(b);
        int parts = count(f, Math.min(2048, boxes));
        check(parts > 0);
        boxes -= parts;
        for (int j = 0; j < parts; j++) {
          int x = f.readShort(),
              y = f.readShort(),
              z = f.readShort(),
              w = f.readShort(),
              h = f.readShort(),
              d = f.readShort();
          check(
              x >= 0 && z >= 0 && y >= -63 && w > 0 && h > 0 && d > 0 && x + w <= n && z + d <= n
                  && y + h <= 320);
          long volume = (long) w * h * d;
          check(volume <= left);
          left -= (int) volume;
          short[] blocks = new short[(int) volume];
          for (int u = 0; u < blocks.length; u++) {
            short id = f.readShort();
            check(id >= 0 && id < p);
            blocks[u] = id;
          }
          b.pieces.add(new Box(x, y, z, w, h, d, blocks));
        }
        int t = count(f, tiles);
        tiles -= t;
        comparisons += (long) t * parts;
        check(comparisons <= 16000000);
        for (int j = 0; j < t; j++) {
          int x = f.readShort(), y = f.readShort(), z = f.readShort();
          check(b.contains(x, y, z));
          b.tiles.add(new Tile(x, y, z, key(f), f.readLong(), key(f)));
        }
        int m = count(f, mobs);
        mobs -= m;
        comparisons += (long) m * parts;
        check(comparisons <= 16000000);
        for (int j = 0; j < m; j++) {
          double x = f.readDouble(), y = f.readDouble(), z = f.readDouble();
          check(b.contains(x, y, z));
          b.residents.add(new Resident(x, y, z, key(f), key(f), f.readLong()));
        }
      }
      check(f.read() == -1);
      return result;
    } catch (DataFormatException e) {
      throw new IOException("Archive compression", e);
    } finally {
      inflater.end();
    }
  }
}
