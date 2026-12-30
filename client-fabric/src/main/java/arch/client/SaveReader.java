package arch.client;

import static arch.Cargo.check;

import arch.*;
import arch.Cargo.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.nbt.*;

/** Read the closed integrated world in two passes: starts, then only intersecting chunks. */
final class SaveReader {
  final Relief r;
  final int x0, z0, n;
  final Cargo archive = new Cargo();
  final Map<String, Short> palette = new LinkedHashMap<>();
  final Map<Pos, List<Piece>> targets = new TreeMap<>();
  int budget;
  WorkerControl control;

  record Pos(int x, int z) implements Comparable<Pos> {
    public int compareTo(Pos b) {
      int k = Integer.compare(x, b.x);
      return k != 0 ? k : Integer.compare(z, b.z);
    }
  }

  record Piece(Building b, Box area) {}

  SaveReader(Relief r, Relief.Origin from) {
    this.r = r;
    x0 = from.x();
    z0 = from.z();
    n = r.n;
    budget = Cargo.cells(n);
  }

  static final class Regions implements Closeable {
    final Path dir;
    RandomAccessFile file;
    Path current;

    Regions(Path dir) {
      this.dir = dir;
    }

    CompoundTag get(int cx, int cz, boolean required) throws IOException {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      Path p = dir.resolve("r." + (cx >> 5) + "." + (cz >> 5) + ".mca");
      if (!p.equals(current)) {
        close();
        current = p;
        if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          file = new RandomAccessFile(p.toFile(), "r");
      }
      int loc = 0;
      if (file != null) {
        file.seek(((cx & 31) + (cz & 31) * 32) * 4L);
        loc = file.readInt();
      }
      if (loc == 0) {
        if (required) throw new IOException("Missing saved chunk " + cx + "," + cz);
        return null;
      }
      check((loc >>> 8) >= 2);
      file.seek((loc >>> 8) * 4096L);
      int len = file.readInt(), codec = file.readUnsignedByte();
      check(len > 1 && len <= (loc & 255) * 4096 - 4);
      byte[] raw = new byte[len - 1];
      file.readFully(raw);
      var data = new ByteArrayInputStream(raw);
      try (var in =
          new DataInputStream(
              switch (codec) {
                case 1 -> new GZIPInputStream(data);
                case 2 -> new InflaterInputStream(data);
                case 3 -> data;
                default -> throw new IOException("Unsupported region compression " + codec);
              })) {
        return NbtIo.read(in, NbtAccounter.create(32L << 20));
      }
    }

    public void close() throws IOException {
      if (file != null) file.close();
      file = null;
    }
  }

  Cargo read(Path world) throws Exception {
    Packs.verify(world);
    var settings =
        NbtIo.readCompressed(
                world.resolve("data/minecraft/world_gen_settings.dat"),
                NbtAccounter.create(16L << 20))
            .getCompoundOrEmpty("data");
    check(
        settings.getLong("seed").orElseThrow() == r.spec.seed()
            && settings.getBooleanOr("generate_structures", false));
    Path base = world.resolve("dimensions/minecraft/overworld");
    try (var region = new Regions(base.resolve("region"));
        var entities = new Regions(base.resolve("entities"))) {
      for (int cx = x0 >> 4; cx <= (x0 + n - 1) >> 4; cx++)
        for (int cz = z0 >> 4; cz <= (z0 + n - 1) >> 4; cz++) {
          if (control != null && (cz & 15) == 0) control.await();
          var chunk = region.get(cx, cz, true);
          check(
              chunk.getIntOr("xPos", Integer.MIN_VALUE) == cx
                  && chunk.getIntOr("zPos", Integer.MIN_VALUE) == cz
                  && chunk.getStringOr("Status", "").equals("minecraft:full"));
          var starts = chunk.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts");
          for (String id : new TreeSet<>(starts.keySet()))
            start(id, starts.getCompoundOrEmpty(id).getListOrEmpty("Children"));
        }
      int processed = 0;
      for (var e : targets.entrySet()) {
        if (control != null && (processed++ & 15) == 0) control.await();
        Pos p = e.getKey();
        readBlocks(region.get(p.x, p.z, true), p, e.getValue());
        var list = entities.get(p.x, p.z, false);
        if (list != null)
          for (var tag : list.getListOrEmpty("Entities")) resident((CompoundTag) tag, e.getValue());
      }
    }
    short[] remap = new short[palette.size()];
    Arrays.fill(remap, (short) -1);
    var all = new ArrayList<>(palette.keySet());
    for (var b : archive.buildings)
      for (var piece : b.pieces()) {
        short[] ids = piece.blocks();
        for (int i = 0; i < ids.length; i++) {
          short id = ids[i];
          if (remap[id] < 0) {
            remap[id] = (short) archive.palette.size();
            archive.palette.add(all.get(id));
          }
          ids[i] = remap[id];
        }
      }
    return archive;
  }

  void start(String id, ListTag parts) throws IOException {
    if (parts.isEmpty()) return;
    int minX = n, minZ = n, maxX = -1, maxZ = -1;
    List<int[]> boxes = new ArrayList<>();
    for (var tag : parts) {
      int[] v = ((CompoundTag) tag).getIntArray("BB").orElseThrow().clone();
      check(v.length == 6);
      v[0] -= x0;
      v[3] -= x0;
      v[2] -= z0;
      v[5] -= z0;
      if (v[0] < 0 || v[2] < 0 || v[3] >= n || v[5] >= n || v[1] < -63 || v[4] > 319) {
        archive.omitted++;
        return;
      }
      check(v[0] <= v[3] && v[1] <= v[4] && v[2] <= v[5]);
      minX = Math.min(minX, v[0]);
      minZ = Math.min(minZ, v[2]);
      maxX = Math.max(maxX, v[3]);
      maxZ = Math.max(maxZ, v[5]);
      boxes.add(v);
    }
    if (!Cargo.near(r, (minX + maxX) / 2, (minZ + maxZ) / 2)) {
      archive.omitted++;
      return;
    }
    Building b = new Building(id, new ArrayList<>());
    archive.buildings.add(b);
    for (var v : boxes) {
      int y = Math.max(-63, v[1] - (v[4] >= 62 ? 4 : 1)),
          w = v[3] - v[0] + 1,
          h = v[4] - y + 1,
          d = v[5] - v[2] + 1;
      long volume = (long) w * h * d;
      check(volume <= budget);
      budget -= (int) volume;
      var box = new Box(v[0], y, v[2], w, h, d, new short[(int) volume]);
      b.pieces().add(box);
      for (int x = (x0 + v[0]) >> 4; x <= (x0 + v[3]) >> 4; x++)
        for (int z = (z0 + v[2]) >> 4; z <= (z0 + v[5]) >> 4; z++)
          targets.computeIfAbsent(new Pos(x, z), k -> new ArrayList<>()).add(new Piece(b, box));
    }
  }

  short state(CompoundTag t) throws IOException {
    String key = t.getStringOr("Name", "");
    // The uneven bedrock floor intersects deep pieces. Never export unbreakable blocks.
    if (key.equals("minecraft:bedrock")) key = "minecraft:deepslate";
    var props = t.getCompoundOrEmpty("Properties");
    if (!props.isEmpty()) {
      var s = new StringJoiner(",", key + "[", "]");
      for (var k : new TreeSet<>(props.keySet())) s.add(k + "=" + props.getStringOr(k, ""));
      key = s.toString();
    }
    check(palette.size() < 8192);
    return palette.computeIfAbsent(key, k -> (short) palette.size());
  }

  void readBlocks(CompoundTag chunk, Pos pos, List<Piece> areas) throws IOException {
    int ox = pos.x * 16 - x0, oz = pos.z * 16 - z0;
    short[][] sec = new short[24][];
    for (Tag entry : chunk.getListOrEmpty("sections")) {
      var t = (CompoundTag) entry;
      int sy = t.getByteOr("Y", (byte) -99);
      if (sy < -4
          || sy >= 20
          || areas.stream()
              .noneMatch(p -> p.area.y() < (sy + 1) * 16 && p.area.y() + p.area.h() > sy * 16))
        continue;
      var blocks = t.getCompoundOrEmpty("block_states");
      var pal = blocks.getListOrEmpty("palette");
      short[] lookup = new short[pal.size()];
      check(lookup.length > 0 && lookup.length <= 4096);
      for (int i = 0; i < lookup.length; i++) lookup[i] = state(pal.getCompoundOrEmpty(i));
      short[] dest = sec[sy + 4] = new short[4096];
      if (lookup.length == 1) {
        Arrays.fill(dest, lookup[0]);
        continue;
      }
      int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(lookup.length - 1)), per = 64 / bits;
      long[] data = blocks.getLongArray("data").orElseThrow();
      for (int i = 0; i < 4096; i++)
        dest[i] = lookup[(int) (data[i / per] >>> (bits * (i % per))) & ((1 << bits) - 1)];
    }
    for (var piece : areas) {
      var b = piece.area;
      for (int y = b.y(); y < b.y() + b.h(); y++)
        for (int z = Math.max(oz, b.z()); z <= Math.min(oz + 15, b.endZ()); z++)
          for (int x = Math.max(ox, b.x()); x <= Math.min(ox + 15, b.endX()); x++)
            b.blocks()[b.index(x, y, z)] =
                sec[(y + 64) >> 4][(y & 15) * 256 + (z - oz) * 16 + x - ox];
    }
    for (Tag entry : chunk.getListOrEmpty("block_entities")) {
      var t = (CompoundTag) entry;
      int x = t.getIntOr("x", 0) - x0, y = t.getIntOr("y", 0), z = t.getIntOr("z", 0) - z0;
      for (var p : areas)
        if (p.area.contains(x, y, z)) {
          var tile = tile(t, x, y, z);
          if (tile != null) p.b.tiles().add(tile);
          break;
        }
    }
  }

  static Tile tile(CompoundTag t, int x, int y, int z) {
    String key = t.getStringOr("LootTable", ""), other = "";
    switch (t.getStringOr("id", "")) {
      case "minecraft:trial_spawner" -> {
        key = t.getStringOr("normal_config", "");
        other = t.getStringOr("ominous_config", "");
      }
      case "minecraft:mob_spawner" ->
          key =
              t.getCompoundOrEmpty("SpawnData").getCompoundOrEmpty("entity").getStringOr("id", "");
      case "minecraft:vault" -> {
        var config = t.getCompoundOrEmpty("config");
        key = config.getStringOr("loot_table", "minecraft:chests/trial_chambers/reward");
        other = config.getCompoundOrEmpty("key_item").getStringOr("id", "minecraft:trial_key");
      }
    }
    return key.isEmpty() ? null : new Tile(x, y, z, key, t.getLongOr("LootTableSeed", 0), other);
  }

  void resident(CompoundTag t, List<Piece> areas) {
    String id = t.getStringOr("id", "");
    if (!Cargo.MOBS.contains(id)) return;
    var pos = t.getListOrEmpty("Pos");
    if (pos.size() != 3) return;
    double x = pos.getDoubleOr(0, 0) - x0,
        y = pos.getDoubleOr(1, 0),
        z = pos.getDoubleOr(2, 0) - z0;
    for (var p : areas)
      if (p.area.contains(x, y, z)) {
        String variant =
            id.equals("minecraft:chest_minecart")
                ? t.getStringOr("LootTable", "")
                : id.equals("minecraft:villager")
                    ? t.getCompoundOrEmpty("VillagerData").getStringOr("profession", "")
                    : "";
        long value = t.getLongOr("LootTableSeed", 0);
        if (id.endsWith("item_frame") || id.equals("minecraft:painting")) {
          var anchor = t.getIntArray("block_pos").orElse(null);
          if (anchor == null || anchor.length != 3) return;
          int ax = anchor[0] - x0, ay = anchor[1], az = anchor[2] - z0;
          if (!p.b.contains(ax, ay, az)) return;
          boolean frame = id.endsWith("item_frame");
          int facing = t.getByteOr(frame ? "Facing" : "facing", (byte) 0);
          int rotation = t.getByteOr("ItemRotation", (byte) 0);
          value = (rotation & 7) * 8 + (facing & 7);
          variant =
              frame
                  ? t.getCompoundOrEmpty("Item").getStringOr("id", "")
                  : t.getStringOr("variant", "minecraft:kebab");
          x = ax + .5;
          y = ay + .5;
          z = az + .5;
        }
        p.b.residents().add(new Resident(x, y, z, id, variant, value));
        break;
      }
  }
}
