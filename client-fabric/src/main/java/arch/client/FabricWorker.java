package arch.client;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** One fresh, private server and one immutable generation request per process. */
public final class FabricWorker implements DedicatedServerModInitializer {
  final Path world = Path.of("source");
  Spec spec;
  Relief.Origin origin;
  byte[] raw;
  int n, x, z, width, total, cursor, done;
  boolean stopping, checked;
  final WorkerControl pace = new WorkerControl(Path.of("."));
  int permits, ticks;
  final List<CompletableFuture<ChunkResult<ChunkAccess>>> pending = new ArrayList<>();
  final Map<String, Short> blocks = new LinkedHashMap<>(), biomes = new LinkedHashMap<>();
  final Map<Integer, Cargo.Tile> features = new TreeMap<>();
  final Map<Long, Strata> cache = new LinkedHashMap<>(16, .75f, true);

  public void onInitializeServer() {
    try (var f = new DataInputStream(Files.newInputStream(Path.of("request.bin")))) {
      spec = Spec.read(f.readUTF());
      origin = new Relief.Origin(f.readInt(), f.readInt());
      if (f.read() != -1) throw new IOException("Trailing request");
      Packs.verify(world);
      x = origin.x();
      z = origin.z();
      n = spec.size();
      width = ((x + n - 1) >> 4) - (x >> 4) + 1;
      total = width * (((z + n - 1) >> 4) - (z >> 4) + 1);
      raw = new byte[Relief.bytes(n)];
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    ServerTickEvents.END_SERVER_TICK.register(this::tick);
    ServerLifecycleEvents.SERVER_STOPPED.register(
        server -> {
          if (!stopping || done != total) return;
          try {
            export();
          } catch (Exception e) {
            e.printStackTrace();
          }
        });
  }

  void tick(MinecraftServer server) {
    if (stopping) return;
    try {
      if (!checked) {
        checked = true;
        var ids = server.getPackRepository().getSelectedIds();
        System.out.println("Generator profile " + ids);
        if (server.overworld().getSeed() != spec.seed()
            || !ids.stream().filter(Packs.ids()::contains).toList().equals(Packs.ids()))
          throw new IOException("Profile mismatch");
      }
      var provider = server.overworld().getChunkSource();
      for (var it = pending.iterator(); it.hasNext(); ) {
        var f = it.next();
        if (!f.isDone()) continue;
        var c = f.join().orElse(null);
        if (c == null) throw new IOException("Chunk unavailable");
        SurveySample.capture(c, x, z, n, raw);
        it.remove();
        done++;
        if (done % 16 == 0 || done == total) progress(90 * done / total);
      }
      if ((ticks++ & 3) == 0) permits = pace.poll();
      int burst = permits < 2 ? (ticks % 5 == 0 ? permits : 0) : Math.min(4, permits);
      while (cursor < total && pending.size() < permits && burst-- > 0) {
        int i = cursor++;
        pending.add(
            provider.getChunkFuture(
                (x >> 4) + i % width, (z >> 4) + i / width, ChunkStatus.FULL, true));
      }
      if (done != total) return;
    } catch (Exception e) {
      done = -1;
      e.printStackTrace();
    }
    stopping = true;
    server.halt(false);
  }

  void progress(int value) throws IOException {
    Files.writeString(Path.of("progress"), Integer.toString(value));
  }

  static short id(Map<String, Short> pool, String key) throws IOException {
    if (pool.size() >= 32767) throw new IOException("Palette overflow");
    return pool.computeIfAbsent(key, k -> (short) pool.size());
  }

  static void unpack(
      CompoundTag container, short[] out, int offset, int size, Map<String, Short> pool)
      throws IOException {
    ListTag list = container.getListOrEmpty("palette");
    if (list.isEmpty() || list.size() > size) throw new IOException("Invalid section");
    short[] table = new short[list.size()];
    for (int i = 0; i < list.size(); i++) {
      String key;
      if (size == 64) key = list.getStringOr(i, "");
      else {
        var tag = list.getCompoundOrEmpty(i);
        key = tag.getStringOr("Name", "");
        var props = tag.getCompoundOrEmpty("Properties");
        if (!props.isEmpty()) {
          var b = new StringJoiner(",", key + "[", "]");
          for (String p : new TreeSet<>(props.keySet())) b.add(p + "=" + props.getStringOr(p, ""));
          key = b.toString();
        }
      }
      table[i] = id(pool, key);
    }
    if (table.length == 1) {
      Arrays.fill(out, offset, offset + size, table[0]);
      return;
    }
    int bits = Math.max(size == 64 ? 1 : 4, 32 - Integer.numberOfLeadingZeros(table.length - 1)),
        per = 64 / bits;
    long[] data = container.getLongArray("data").orElseThrow();
    for (int j = 0; j < size; j++)
      out[offset + j] = table[(int) (data[j / per] >>> (bits * (j % per))) & ((1 << bits) - 1)];
  }

  Strata source(SaveReader.Regions regions, int cx, int cz) throws IOException {
    long key = ((long) cx << 32) | (cz & 0xffffffffL);
    var chunk = cache.get(key);
    if (chunk != null) return chunk;
    chunk = new Strata();
    var root = regions.get(cx, cz, true);
    for (var tag : root.getListOrEmpty("block_entities")) {
      var entity = (CompoundTag) tag;
      int u = entity.getIntOr("x", 0) - x,
          v = entity.getIntOr("z", 0) - z,
          y = entity.getIntOr("y", -65);
      if (u < 0 || u >= n || v < 0 || v >= n || y < -63 || y > 319) continue;
      var tile = SaveReader.tile(entity, u, y, v);
      if (tile != null) features.put(((y + 64) * n + v) * n + u, tile);
    }
    int seen = 0;
    for (var tag : root.getListOrEmpty("sections")) {
      var section = (CompoundTag) tag;
      int sy = section.getByteOr("Y", (byte) -99) + 4;
      if (sy < 0 || sy >= 24) continue;
      unpack(section.getCompoundOrEmpty("block_states"), chunk.blocks, sy * 4096, 4096, blocks);
      unpack(section.getCompoundOrEmpty("biomes"), chunk.zones, sy * 64, 64, biomes);
      seen |= 1 << sy;
    }
    if (seen != 0xffffff) throw new IOException("Missing sections");
    if (cache.size() >= 12) cache.remove(cache.keySet().iterator().next());
    cache.put(key, chunk);
    return chunk;
  }

  void export() throws Exception {
    var relief = new Relief(spec, raw);
    pace.await();
    var reader = new SaveReader(relief, origin);
    reader.control = pace;
    var cargo = reader.read(world);
    Files.write(Path.of("structures"), cargo.encode(n));
    Files.write(Path.of("surface"), raw);
    progress(92);
    int side = Strata.side(n);
    try (var regions =
            new SaveReader.Regions(world.resolve("dimensions/minecraft/overworld/region"));
        var out =
            new DataOutputStream(
                new BufferedOutputStream(Files.newOutputStream(Path.of("frames"))))) {
      for (int cz = 0; cz < side; cz++) {
        for (int cx = 0; cx < side; cx++) {
          if ((cx & 7) == 0) pace.await();
          var frame = new Strata();
          for (int v = cz * 16; v < Math.min(n, cz * 16 + 16); v++)
            for (int u = cx * 16; u < Math.min(n, cx * 16 + 16); u++) {
              int px = x + u, pz = z + v;
              var src = source(regions, px >> 4, pz >> 4);
              int i = (v & 15) * 16 + (u & 15);
              frame.original[i] = raw[(v * n + u) * 2];
              for (int y = -64; y < 320; y++)
                frame.blocks[Strata.index(u, y, v)] = src.blocks[Strata.index(px, y, pz)];
              if ((u & 3) == 0 && (v & 3) == 0)
                for (int y = -64; y < 320; y += 4)
                  frame.zones[Strata.biome(u, y, v)] = src.zones[Strata.biome(px, y, pz)];
            }
          byte[] data = frame.encode();
          out.writeInt(data.length);
          out.write(data);
        }
        progress(92 + 7 * (cz + 1) / side);
      }
    }
    try (var out = new DataOutputStream(Files.newOutputStream(Path.of("palette")))) {
      out.writeInt(Strata.MAGIC);
      out.writeInt(n);
      for (var pool : List.of(blocks, biomes)) {
        out.writeInt(pool.size());
        for (String key : pool.keySet()) out.writeUTF(key);
      }
    }
    // Dungeon rooms are placed features, absent from structures.starts.
    // Avoid duplicating an already relocated structure's loot at its old depth.
    for (var building : cargo.buildings)
      for (var tile : building.tiles())
        features.remove(((tile.y() + 64) * n + tile.z()) * n + tile.x());
    try (var out =
        new DataOutputStream(
            new BufferedOutputStream(Files.newOutputStream(Path.of("features"))))) {
      out.writeInt(features.size());
      for (var t : features.values()) {
        out.writeShort(t.x());
        out.writeShort(t.y());
        out.writeShort(t.z());
        out.writeUTF(t.key());
        out.writeLong(t.seed());
        out.writeUTF(t.secondary());
      }
    }
    System.out.println(
        "REGEN5 completed " + total + " chunks and " + cargo.buildings.size() + " structures");
    Files.writeString(Path.of("complete"), spec.id().toString(), StandardOpenOption.CREATE_NEW);
  }
}
