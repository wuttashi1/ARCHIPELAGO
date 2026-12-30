package arch.server;

import arch.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.LimitedRegion;

/** Immutable disk-backed strata. The only producer is the local Fabric worker. */
final class Volume {
  final BlockData[] blocks;
  final Biome[] biomes;
  final int side;
  final long[] offsets;
  final int[] lengths;
  final Path file;

  private Volume(DataInputStream in, int n, Path file) throws IOException {
    if (in.readInt() != Strata.MAGIC || in.readInt() != n)
      throw new IOException("Generator format");
    this.file = file;
    side = Strata.side(n);
    offsets = new long[side * side];
    lengths = new int[side * side];
    blocks = new BlockData[count(in, 32767)];
    for (int i = 0; i < blocks.length; i++) {
      String state = in.readUTF();
      if (!state.startsWith("minecraft:")
          || state.contains("command_block")
          || state.startsWith("minecraft:structure_block")
          || state.startsWith("minecraft:jigsaw"))
        throw new IOException("Unsupported state " + state);
      blocks[i] = Bukkit.createBlockData(state);
    }
    biomes = new Biome[count(in, 512)];
    for (int i = 0; i < biomes.length; i++) {
      var key = NamespacedKey.fromString(in.readUTF());
      if (key == null || (biomes[i] = Registry.BIOME.get(key)) == null)
        throw new IOException("Unknown biome " + key);
    }
  }

  static int count(DataInputStream in, int limit) throws IOException {
    int size = in.readInt();
    if (size < 1 || size > limit) throw new IOException("Invalid volume length");
    return size;
  }

  static void append(Path job, int n, DataOutputStream out, TickBudget pace) throws IOException {
    Path palette = job.resolve("palette");
    if (Files.size(palette) > 8_000_000) throw new IOException("Palette size");
    Files.copy(palette, out);
    try (var f =
        new DataInputStream(new BufferedInputStream(Files.newInputStream(job.resolve("frames"))))) {
      for (int i = 0; i < Strata.side(n) * Strata.side(n); i++) {
        if (pace != null && (i & 15) == 0) pace.checkpoint();
        int size = count(f, Strata.LIMIT);
        byte[] frame = new byte[size];
        f.readFully(frame);
        out.writeInt(size);
        out.write(frame);
      }
      if (f.read() != -1) throw new IOException("Extra volume data");
    }
  }

  static void preflight(Path dir, int n, LandingPlan plan) throws IOException {
    var reserved = plan.reserved;
    Map<Integer, List<Cargo.Tile>> features = new HashMap<>();
    try (var input =
        new DataInputStream(
            new BufferedInputStream(Files.newInputStream(dir.resolve("features"))))) {
      int count = input.readInt();
      Cargo.check(count >= 0 && count <= 100000);
      for (int k = 0; k < count; k++) {
        int x = input.readShort(), y = input.readShort(), z = input.readShort();
        Cargo.check(x >= 0 && x < n && z >= 0 && z < n && y >= -63 && y <= 319);
        var tile = new Cargo.Tile(x, y, z, input.readUTF(), input.readLong(), input.readUTF());
        features
            .computeIfAbsent((z >> 4) * Strata.side(n) + (x >> 4), ignored -> new ArrayList<>())
            .add(tile);
      }
      Cargo.check(input.read() == -1);
    }
    Volume v;
    try (var f =
        new DataInputStream(
            new BufferedInputStream(Files.newInputStream(dir.resolve("palette"))))) {
      v = new Volume(f, n, null);
      if (f.read() != -1) throw new IOException("Invalid palette");
    }
    try (var f =
        new DataInputStream(new BufferedInputStream(Files.newInputStream(dir.resolve("frames"))))) {
      for (int i = 0; i < v.offsets.length; i++) {
        if (plan.pace != null && (i & 7) == 0) plan.pace.checkpoint();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        byte[] frame = new byte[count(f, Strata.LIMIT)];
        f.readFully(frame);
        var data = Strata.read(frame, v.blocks.length, v.biomes.length);
        for (var t : features.getOrDefault(i, List.of())) {
          int index = Strata.index(t.x(), t.y(), t.z());
          var state = v.blocks[data.blocks[index]].getAsString();
          LandingPlan.checkTile(new CargoTemplate.State(state).name(), t);
          plan.features.add(new LandingPlan.Feature(t, state));
        }
        for (int p = 0; p < 256; p++) {
          int x = i % v.side * 16 + p % 16,
              z = i / v.side * 16 + p / 16,
              y = 31 + (data.original[p] & 255);
          if (x >= n || z >= n || y < 63) continue;
          Material floor = v.blocks[data.blocks[Strata.index(x, y, z)]].getMaterial();
          if (!floor.isSolid()
              || !floor.isOccluding()
              || Journey.danger(floor)
              || !v.blocks[data.blocks[Strata.index(x, y + 1, z)]].getMaterial().isAir()
              || !v.blocks[data.blocks[Strata.index(x, y + 2, z)]].getMaterial().isAir())
            reserved.set(z * n + x);
        }
      }
      if (f.read() != -1) throw new IOException("Extra frames");
    }
  }

  static Volume load(DataInputStream in, FileChannel ch, int n, Path file) throws IOException {
    var v = new Volume(in, n, file);
    for (int i = 0; i < v.lengths.length; i++) {
      int len = count(in, Strata.LIMIT);
      v.offsets[i] = ch.position();
      v.lengths[i] = len;
      ch.position(ch.position() + len);
    }
    return v;
  }

  Strata get(int u, int v) {
    int i = (v >> 4) * side + (u >> 4);
    byte[] data = new byte[lengths[i]];
    try (var f = new RandomAccessFile(file.toFile(), "r")) {
      f.seek(offsets[i]);
      f.readFully(data);
      return Strata.read(data, blocks.length, biomes.length);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // At the shoreline only replace the upper cap. Keep the original deep rock, caves and ores.
  boolean exact(Shelf.Field field, Strata frame, int u, int v) {
    int n = field.survey().span();
    if (u < 0 || v < 0 || u >= n || v >= n) return false;
    int h = field.level(v * n + u);
    return h == (frame.original[(v & 15) * 16 + (u & 15)] & 255) - 32
        && Math.min(Math.min(u, v), Math.min(n - 1 - u, n - 1 - v)) >= 6;
  }

  // Adjacent Paper feature passes can write through the edge of a populated chunk.
  // Reconcile exactly once at FULL, before placing the templates. Never run on ordinary loads.
  void finish(Shelf.Field f, Strata frame, Chunk chunk) {
    int u0 = chunk.getX() * 16 - f.survey().x(),
        v0 = chunk.getZ() * 16 - f.survey().z(),
        n = f.survey().span();
    var snapshot = chunk.getChunkSnapshot(false, false, false);
    for (int z = 0; z < 16 && v0 + z < n; z++)
      for (int x = 0; x < 16 && u0 + x < n; x++) {
        int u = u0 + x, v = v0 + z;
        int floor = Math.min(f.level(v * n + u) + 63, 31 + (frame.original[z * 16 + x] & 255));
        int max = exact(f, frame, u, v) ? 319 : Math.min(54, floor - 7);
        for (int y = -64; y <= max; y++) {
          BlockData goal = blocks[frame.blocks[Strata.index(x, y, z)]];
          Material old = snapshot.getBlockType(x, y, z);
          if (old == goal.getMaterial()
              && (old.isAir() || snapshot.getBlockData(x, y, z).equals(goal))) continue;
          var block = chunk.getBlock(x, y, z);
          if (!old.isAir()) block.getState();
          block.setBlockData(goal, false);
        }
      }
  }

  void apply(Shelf.Field field, Strata frame, int x, int z, int u, int v, LimitedRegion region) {
    int i = v * field.survey().span() + u;
    boolean exact = exact(field, frame, u, v);
    int floor =
        Math.min(field.level(i) + 63, 31 + (frame.original[(v & 15) * 16 + (u & 15)] & 255));
    int max = exact ? 319 : Math.min(54, floor - 7);
    for (int y = -64; y <= max; y++) {
      BlockData state = blocks[frame.blocks[Strata.index(u, y, v)]];
      Material old = region.getType(x, y, z);
      if (old != state.getMaterial()
          || (!old.isAir() && !region.getBlockData(x, y, z).equals(state)))
        region.setBlockData(x, y, z, state);
    }
    if ((u & 3) == 0 && (v & 3) == 0) {
      for (int y = -64; y <= max; y += 4)
        region.setBiome(x, y, z, biomes[frame.zones[Strata.biome(u, y, v)]]);
    }
  }
}
