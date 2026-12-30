package arch.server;

import static arch.Relief.*;

import arch.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.generator.*;

/** Applied once, at feature generation of previously ungenerated chunks. */
final class Shelf extends BlockPopulator {
  volatile UUID sea;
  static final int APRON = 128;
  static final int VERSION = 0x41524332;
  final List<Field> fields = new CopyOnWriteArrayList<>();
  final Biome[] biomes = new Biome[BIOMES.length];
  final Path root;

  Shelf(Path root) throws IOException {
    this.root = Files.createDirectories(root.resolve("coasts"));
    for (int j = 0; j < BIOMES.length; j++)
      biomes[j] = Objects.requireNonNull(Registry.BIOME.get(NamespacedKey.minecraft(BIOMES[j])));
    try (var paths = Files.list(this.root)) {
      for (var p : paths.filter(t -> t.toString().endsWith(".coast")).toList()) fields.add(read(p));
    }
  }

  record Field(
      Survey survey,
      Spec spec,
      UUID owner,
      UUID approval,
      ByteBuffer surface,
      Blueprints structures,
      Volume volume) {
    boolean covers(int x, int z) {
      return x + 15 >= survey.x() - APRON
          && z + 15 >= survey.z() - APRON
          && x < survey.x() + survey.span() + APRON
          && z < survey.z() + survey.span() + APRON;
    }

    int level(int i) {
      return (surface.get(i * 2) & 255) - 32;
    }

    int zone(int i) {
      int n = survey.span(), offset = 2 * n * n;
      return surface.capacity() == offset
          ? (surface.get(i * 2 + 1) & 255) >>> 4
          : surface.get(offset + biomeIndex(n, i)) & 255;
    }

    int kind(int i) {
      return surface.get(i * 2 + 1) & 15;
    }
  }

  Field commit(Path tmp, UUID id) throws IOException {
    return commit(tmp, id, null);
  }

  Field commit(Path tmp, UUID id, Field prepared) throws IOException {
    Path path = root.resolve(id + ".coast");
    if (Files.exists(path)) throw new IOException("Occupied");
    Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
    Field field = prepared == null ? read(path) : prepared;
    if (prepared != null) {
      try (var channel = FileChannel.open(path, StandardOpenOption.READ)) {
        int length = prepared.surface.capacity();
        field =
            new Field(
                prepared.survey,
                prepared.spec,
                prepared.owner,
                prepared.approval,
                channel.map(FileChannel.MapMode.READ_ONLY, channel.size() - length, length),
                prepared.structures,
                prepared.volume);
      }
    }
    fields.add(field);
    return field;
  }

  Field read(Path path) throws IOException {
    return read(path, path);
  }

  // Validate/index the entire generated volume on a worker before publishing the name.
  Field read(Path path, Path destination) throws IOException {
    try (FileChannel c = FileChannel.open(path, StandardOpenOption.READ)) {
      var f = new DataInputStream(java.nio.channels.Channels.newInputStream(c));
      int format = f.readInt();
      if (format != VERSION && format != VERSION + 1 && format != VERSION + 2)
        throw new IOException("Coast version");
      var spec = Spec.read(f.readUTF());
      UUID owner = UUID.fromString(f.readUTF());
      String approval = f.readUTF();
      int len = f.readInt();
      if (len < 1 || len > 1000000) throw new IOException("Survey size");
      var map = Survey.decode(f.readNBytes(len));
      Blueprints structures = format == VERSION ? new Blueprints() : Blueprints.read(f, map.span());
      Volume volume = format == VERSION + 2 ? Volume.load(f, c, map.span(), destination) : null;
      long bytes = c.size() - c.position();
      int old = 2 * spec.size() * spec.size();
      if (map.span() != spec.size()
          || (bytes != old && bytes != Relief.bytes(spec.size()))
          || !map.fingerprint().equals(Packs.PROFILE.fingerprint()))
        throw new IOException("Coast data mismatch");
      ByteBuffer data =
          path.equals(destination)
              ? c.map(FileChannel.MapMode.READ_ONLY, c.position(), bytes)
              : ByteBuffer.wrap(f.readNBytes((int) bytes)).asReadOnlyBuffer();
      for (int k = old; k < bytes; k++)
        if ((data.get(k) & 255) >= biomes.length) throw new IOException("Coast biome ID");
      return new Field(
          map,
          spec,
          owner,
          approval.isEmpty() ? null : UUID.fromString(approval),
          data,
          structures,
          volume);
    }
  }

  Path store(Relief r, Survey map, UUID owner, UUID approval) throws IOException {
    return store(r, map, owner, approval, new Blueprints());
  }

  Path store(Relief r, Survey map, UUID owner, UUID approval, Blueprints structures)
      throws IOException {
    return store(r, map, owner, approval, structures, null, null);
  }

  Path store(
      Relief r,
      Survey map,
      UUID owner,
      UUID approval,
      Blueprints structures,
      Path volume,
      TickBudget pace)
      throws IOException {
    Path tmp = Files.createTempFile(root, "publish-", ".tmp");
    try (var stream = new FileOutputStream(tmp.toFile());
        var f = new DataOutputStream(new BufferedOutputStream(stream))) {
      f.writeInt(volume != null ? VERSION + 2 : structures.count == 0 ? VERSION : VERSION + 1);
      f.writeUTF(r.spec.encode());
      f.writeUTF(owner.toString());
      f.writeUTF(approval == null ? "" : approval.toString());
      byte[] raw = map.encode();
      f.writeInt(raw.length);
      f.write(raw);
      if (structures.count > 0 || volume != null) structures.write(f);
      if (volume != null) Volume.append(volume, r.n, f, pace);
      f.write(r.surface());
      f.flush();
      stream.getFD().sync();
    } catch (IOException | RuntimeException ex) {
      Files.deleteIfExists(tmp);
      throw ex;
    }
    return tmp;
  }

  static final Material[] LOG = {
    Material.OAK_LOG,
    Material.BIRCH_LOG,
    Material.SPRUCE_LOG,
    Material.JUNGLE_LOG,
    Material.ACACIA_LOG,
    Material.CHERRY_LOG
  };
  static final Material[] LEAF = {
    Material.OAK_LEAVES,
    Material.BIRCH_LEAVES,
    Material.SPRUCE_LEAVES,
    Material.JUNGLE_LEAVES,
    Material.ACACIA_LEAVES,
    Material.CHERRY_LEAVES
  };

  static Material top(int kind, int h, int variant) {
    if (h < 0) return h < -6 && (variant & 3) != 0 ? Material.GRAVEL : Material.SAND;
    return switch (kind) {
      case SAND -> Material.SAND;
      case STONE -> (variant & 7) == 0 ? Material.ANDESITE : Material.STONE;
      case GRAVEL -> Material.GRAVEL;
      case SNOW -> Material.SNOW_BLOCK;
      case DIRT -> Material.COARSE_DIRT;
      case RED -> Material.RED_SAND;
      default -> Material.GRASS_BLOCK;
    };
  }

  @Override
  public void populate(WorldInfo world, Random unused, int cx, int cz, LimitedRegion region) {
    int ox = cx << 4, oz = cz << 4;
    for (var f : fields)
      if (f.covers(ox, oz) && world.getUID().equals(f.survey.world())) {
        paint(f, ox, oz, region, world);
        if (world.getUID().equals(sea)) return;
      }
    if (world.getUID().equals(sea)) paint(null, ox, oz, region, world);
  }

  // Features in the next chunk can cross back into a chunk that already ran its populator.
  // At FULL all neighbours have completed FEATURES. Only inspect first generation, never reload.
  int finish(Chunk chunk) {
    int ox = chunk.getX() << 4, oz = chunk.getZ() << 4;
    int removed = 0;
    if (chunk.getWorld().getUID().equals(sea)) {
      Field field = null;
      for (var f : fields)
        if (f.covers(ox, oz) && sea.equals(f.survey.world())) {
          field = f;
          break;
        }
      Strata frame = frame(field, ox, oz);
      if (frame != null) field.volume.finish(field, frame, chunk);
      for (int x = ox; x < ox + 16; x++)
        for (int z = oz; z < oz + 16; z++) {
          if (frame != null
              && field.volume.exact(field, frame, x - field.survey.x(), z - field.survey.z()))
            continue;
          int roof = chunk.getWorld().getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
          if (roof <= 62) continue;
          int u = field == null ? -10 : x - field.survey.x(),
              v = field == null ? -10 : z - field.survey.z();
          int n = field == null ? 0 : field.survey.span();
          int floor =
              u >= 0 && v >= 0 && u < n && v < n ? Math.max(62, 63 + field.level(v * n + u)) : 62;
          for (int y = roof; y > floor; y--) {
            var b = chunk.getBlock(x & 15, y, z & 15);
            Material m = b.getType();
            if (m.isAir()
                || y == floor + 1
                    && floor > 62
                    && (m == Material.SHORT_GRASS || m == Material.DANDELION)) continue;
            if (field != null
                && (Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m))
                && planned(field, u, v, y, m)) continue;
            b.setType(Material.AIR, false);
            removed++;
          }
        }
      if (field != null) field.structures.place(chunk, field.survey.x(), field.survey.z());
      return removed;
    }
    for (Field f : fields) {
      if (!f.covers(ox, oz) || !chunk.getWorld().getUID().equals(f.survey.world())) continue;
      int n = f.survey.span();
      for (int x = ox; x < ox + 16; x++)
        for (int z = oz; z < oz + 16; z++) {
          int u = x - f.survey.x(), v = z - f.survey.z();
          int a = Math.max(0, Math.max(-u, u - n + 1)), b = Math.max(0, Math.max(-v, v - n + 1));
          if (a * a + b * b >= APRON * APRON) continue;
          int roof = chunk.getWorld().getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
          if (roof <= 62) continue;
          int floor;
          if (a == 0 && b == 0) floor = Math.max(62, 63 + f.level(v * n + u));
          else {
            floor = 62;
            if (chunk.getBlock(x & 15, 62, z & 15).getType() != Material.WATER) {
              // The outer transition retains the native terrain. Keep continuous ground intact.
              while (floor < roof && chunk.getBlock(x & 15, floor + 1, z & 15).getType().isSolid())
                floor++;
            }
          }
          for (int y = roof; y > floor; y--) {
            var block = chunk.getBlock(x & 15, y, z & 15);
            Material m = block.getType();
            if (m.isAir()
                || (y == floor + 1
                    && floor > 62
                    && (m == Material.SHORT_GRASS || m == Material.DANDELION))) continue;
            if ((Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m)) && planned(f, u, v, y, m))
              continue;
            if (m == Material.WATER
                || m == Material.LAVA
                || block.getBlockData() instanceof Leaves l && l.isPersistent()) continue;
            if (Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m) || debris(m)) {
              block.setType(Material.AIR, false);
              removed++;
            }
          }
        }
    }
    return removed;
  }

  static boolean debris(Material m) {
    return switch (m) {
      case VINE,
          MOSS_CARPET,
          LEAF_LITTER,
          STONE,
          ANDESITE,
          GRASS_BLOCK,
          DIRT,
          PODZOL,
          COARSE_DIRT,
          COBBLESTONE,
          MOSSY_COBBLESTONE,
          SHORT_GRASS,
          TALL_GRASS,
          BROWN_MUSHROOM,
          RED_MUSHROOM,
          FERN,
          LARGE_FERN,
          SNOW,
          SHORT_DRY_GRASS,
          TALL_DRY_GRASS ->
          true;
      default -> false;
    };
  }

  static int trunk(long seed, int x, int z, int k) {
    return 4 + (mix(seed, x, z) & 3) + (k == 2 ? 3 : 0);
  }

  static int radius(int k, int height, int dy) {
    if (dy < (k == 2 ? 2 : height - 2) || dy > height + 1) return -1;
    return dy >= height ? 1 : k == 2 ? 1 + dy % 3 : k == 5 ? 3 : 2;
  }

  static boolean planned(Field f, int u, int v, int y, Material type) {
    int n = f.survey.span();
    for (int z = Math.max(0, v - 3); z <= Math.min(v + 3, n - 1); z++)
      for (int x = Math.max(0, u - 3); x <= Math.min(u + 3, n - 1); x++) {
        int i = z * n + x, k = f.kind(i) - OAK;
        if (k < 0) continue;
        int dy = y - 63 - f.level(i),
            height = trunk(f.spec.seed(), f.survey.x() + x, f.survey.z() + z, k);
        int dx = Math.abs(x - u), dz = Math.abs(z - v);
        if (type == LOG[k] && dx + dz == 0 && dy > 0 && dy <= height) return true;
        int radius = radius(k, height, dy);
        if (type == LEAF[k] && Math.max(dx, dz) <= radius && dx + dz <= radius + 1) return true;
      }
    return false;
  }

  Field field(int x, int z) {
    for (Field f : fields) {
      Survey s = f.survey;
      if (s.world().equals(sea)
          && x >= s.x()
          && z >= s.z()
          && x < s.x() + s.span()
          && z < s.z() + s.span()) return f;
    }
    return null;
  }

  Biome surface(Field f, int x, int z) {
    if (f == null) return Biome.OCEAN;
    Survey s = f.survey;
    int u = x - s.x(), v = z - s.z(), n = s.span();
    if (u < 0 || v < 0 || u >= n || v >= n) return Biome.OCEAN;
    int i = v * n + u, h = f.level(i);
    if (h < 0) return Biome.OCEAN;
    Biome biome = biomes[f.zone(i)];
    if (h <= 1) return biome == Biome.SNOWY_BEACH ? biome : Biome.BEACH;
    return biome;
  }

  static Strata frame(Field f, int x, int z) {
    if (f == null || f.volume == null) return null;
    int u = x - f.survey.x(), v = z - f.survey.z();
    if (u < 0 || v < 0 || u >= f.survey.span() || v >= f.survey.span()) return null;
    return f.volume.get(u, v);
  }

  void paint(Field f, int ox, int oz, LimitedRegion r, WorldInfo world) {
    var s = f == null ? null : f.survey;
    int n = s == null ? 1 : s.span();
    long seed = f == null ? 0 : f.spec.seed();
    var frame = frame(f, ox, oz);
    boolean open = f == null || s.world().equals(sea);
    for (int x = ox; x < ox + 16; x++)
      for (int z = oz; z < oz + 16; z++) {
        int u = s == null ? -APRON : x - s.x(), v = s == null ? -APRON : z - s.z();
        int a = Math.max(0, Math.max(-u, u - n + 1)), b = Math.max(0, Math.max(-v, v - n + 1));
        double dist = Math.sqrt(a * a + b * b);
        if (!open && dist >= APRON) continue;
        int i = Math.clamp(v, 0, n - 1) * n + Math.clamp(u, 0, n - 1);
        if (frame != null && dist == 0 && f.volume.exact(f, frame, u, v)) {
          f.volume.apply(f, frame, x, z, u, v, r);
          continue;
        }
        int hash = mix(seed, u, v);
        int y0 = r.getHighestBlockYAt(x, z, HeightMap.OCEAN_FLOOR),
            surface = r.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
        while (y0 > 1) {
          Material m = r.getType(x, y0, z);
          if (!Tag.LOGS.isTagged(m) && !Tag.LEAVES.isTagged(m) && m.isSolid()) break;
          y0--;
        }
        int h = f == null ? 39 : 63 + f.level(i), kind = f == null ? SAND : f.kind(i);
        if (open && dist > 0) {
          double t = smooth(dist / 48.);
          int bed =
              (int)
                  Math.round(
                      39
                          + noise(sea.getMostSignificantBits(), x / 67., z / 67.) * 9
                          + noise(sea.getLeastSignificantBits(), x / 19., z / 19.) * 3);
          h = (int) Math.round(h + (bed - h) * t);
          kind = SAND;
        } else if (dist > 0) {
          double coast =
              dist
                  + noise(seed + 711, u / 43., v / 43.)
                      * Math.min(16, Math.min(dist, APRON - dist) * .32);
          double t = smooth((coast - 28) / 100.);
          if (t >= 1) continue;
          int seabed = 39 + (int) (noise(seed + 55, x / 18., z / 18.) * 5);
          h = (int) Math.round(h + (seabed - h) * smooth(dist / 24.));
          h = (int) Math.round(h + (y0 - h) * t);
          if (t > .95 && Math.abs(h - y0) < 2) continue;
          kind = h <= 65 ? SAND : GRASS;
        }
        Material top = top(kind, h - 63, hash);
        // Replace the surface only, leaving native underground caves and ores below the cap.
        int start = Math.max(1, Math.min(h - 4, y0 - 2));
        for (int y = start; y <= Math.min(317, Math.max(surface + 1, Math.max(h + 1, 62))); y++) {
          Material block;
          if (y > h) block = y < 63 ? Material.WATER : Material.AIR;
          else if (y == h) block = top;
          else if (y < h - 3) block = Material.STONE;
          else
            block =
                switch (top) {
                  case SAND -> Material.SANDSTONE;
                  case RED_SAND -> Material.RED_SANDSTONE;
                  case GRASS_BLOCK, COARSE_DIRT, SNOW_BLOCK -> Material.DIRT;
                  default -> Material.STONE;
                };
          if (r.getType(x, y, z) != block) r.setType(x, y, z, block);
        }
        if ((open || dist < 24) && (x & 3) == 0 && (z & 3) == 0) {
          Biome type = surface(f, x, z);
          int low = open && type == Biome.OCEAN ? world.getMinHeight() : 32;
          for (int y = low; y < world.getMaxHeight(); y += 4) r.setBiome(x, y, z, type);
        }
        if (frame != null && dist == 0) f.volume.apply(f, frame, x, z, u, v, r);
        if (dist == 0
            && h > 65
            && top == Material.GRASS_BLOCK
            && kind < OAK
            && (hash & 7) == 0
            && Math.abs(x - s.sx()) + Math.abs(z - s.sz()) > 5)
          r.setType(x, h + 1, z, (hash & 63) == 0 ? Material.DANDELION : Material.SHORT_GRASS);
      }
    if (f == null || f.volume != null) return;
    // Neighbouring anchors draw only their own pixels in this chunk. Order is irrelevant.
    for (int x = ox - 3; x < ox + 19; x++)
      for (int z = oz - 3; z < oz + 19; z++) {
        int u = s == null ? -APRON : x - s.x(), v = s == null ? -APRON : z - s.z();
        if (u < 0 || v < 0 || u >= n || v >= n) continue;
        int i = v * n + u, k = f.kind(i) - OAK;
        if (k < 0) continue;
        int h = 63 + f.level(i), height = trunk(seed, x, z, k);
        var leaves = (Leaves) LEAF[k].createBlockData();
        for (int dy = k == 2 ? 2 : height - 2; dy <= height + 1; dy++) {
          int radius = radius(k, height, dy);
          for (int ax = Math.max(ox, x - radius); ax <= Math.min(ox + 15, x + radius); ax++)
            for (int az = Math.max(oz, z - radius); az <= Math.min(oz + 15, z + radius); az++) {
              int d = Math.abs(ax - x) + Math.abs(az - z);
              if (d > radius + 1 || !r.getType(ax, h + dy, az).isAir()) continue;
              leaves.setDistance(Math.max(1, d + Math.max(0, dy - height)));
              r.setBlockData(ax, h + dy, az, leaves);
            }
        }
        if (x >= ox && x < ox + 16 && z >= oz && z < oz + 16)
          for (int y = 1; y <= height; y++) r.setType(x, h + y, z, LOG[k]);
      }
  }
}
