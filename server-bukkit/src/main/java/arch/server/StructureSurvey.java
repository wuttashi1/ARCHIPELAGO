package arch.server;

import arch.Relief;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.util.BoundingBox;

/**
 * One transient, uninhabited vanilla dimension. Locate starts at low status, then generate only the
 * real structures in FULL chunks. World and entity access remain on the tick thread.
 */
final class StructureSurvey {
  final Imports task;
  final Relief relief;
  final Relief.Origin origin;
  final int n;
  final Blueprints plan = new Blueprints();
  final BitSet reserved = new BitSet();
  final String name = "arch_source_" + UUID.randomUUID().toString().replace("-", "");
  final long until = System.nanoTime() + TimeUnit.MINUTES.toNanos(14);
  World source;
  Object cache, status;
  Method future, unwrap, starts, valid;

  record Pos(int x, int z) {}

  final ArrayDeque<Pos> scan = new ArrayDeque<>(), full = new ArrayDeque<>();
  final List<Pos> batch = new ArrayList<>();
  CompletableFuture<List<CompletableFuture<?>>> replies;
  final Set<String> seen = new HashSet<>();
  final Map<Pos, List<Area>> patches = new LinkedHashMap<>();
  final Queue<Area> capture = new ArrayDeque<>();
  final ArrayDeque<Area> window = new ArrayDeque<>();
  final Set<Chunk> tickets = new HashSet<>();
  final Map<Pos, CompletableFuture<?>> loading = new LinkedHashMap<>();
  int stage, generated;
  boolean closed;

  record Area(int x, int y, int z, int endX, int endY, int endZ) {
    Area join(Area b) {
      return new Area(
          Math.min(x, b.x),
          Math.min(y, b.y),
          Math.min(z, b.z),
          Math.max(endX, b.endX),
          Math.max(endY, b.endY),
          Math.max(endZ, b.endZ));
    }
  }

  StructureSurvey(Imports task, Relief relief, Relief.Origin origin) {
    this.task = task;
    this.relief = relief;
    this.origin = origin;
    n = relief.n;
  }

  void open() throws Exception {
    var creator = new WorldCreator(name).seed(relief.spec.seed()).generateStructures(true);
    if (Claims.PAPER != null) {
      Class<?> pos = Class.forName("io.papermc.paper.math.Position");
      WorldCreator.class
          .getMethod("forcedSpawnPosition", pos, float.class, float.class)
          .invoke(
              creator,
              pos.getMethod("block", int.class, int.class, int.class).invoke(null, 0, 90, 0),
              0f,
              0f);
    }
    source = Objects.requireNonNull(creator.createWorld());
    if (source.getSeed() != relief.spec.seed()
        || !source.getPopulators().isEmpty()
        || source == task.a.world()
        || !source.getPlayers().isEmpty()
        || !source.getName().equals(name)) throw new IOException("Unexpected source");
    source.setAutoSave(false);
    Object handle = Worldgen.read(source, "getHandle");
    cache = Worldgen.read(handle, "getChunkSource");
    Class<?> type = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
    status = type.getField("STRUCTURE_STARTS").get(null);
    future =
        cache.getClass().getMethod("getChunkFuture", int.class, int.class, type, boolean.class);
    unwrap =
        Class.forName("net.minecraft.server.level.ChunkResult").getMethod("orElse", Object.class);
    starts = Class.forName("net.minecraft.world.level.chunk.ChunkAccess").getMethod("getAllStarts");
    valid =
        Class.forName("net.minecraft.world.level.levelgen.structure.StructureStart")
            .getMethod("isValid");
    for (int z = origin.z() >> 4; z <= (origin.z() + n - 1) >> 4; z++)
      for (int x = origin.x() >> 4; x <= (origin.x() + n - 1) >> 4; x++) scan.add(new Pos(x, z));
    task.a.getLogger().info("Structure survey · " + scan.size() + " start chunks");
  }

  boolean discover() throws Exception {
    if (replies != null) {
      if (!replies.isDone()) return false;
      var results = replies.join();
      for (var result : results) if (!result.isDone()) return false;
      for (int i = 0; i < results.size(); i++) {
        var chunk = unwrap.invoke(results.get(i).join(), (Object) null);
        if (chunk == null) throw new IOException("Missing start chunk");
        for (var start : ((Map<?, ?>) starts.invoke(chunk)).values()) {
          if ((boolean) valid.invoke(start)) {
            full.add(batch.get(i));
            break;
          }
        }
      }
      replies = null;
      batch.clear();
    }
    if (scan.isEmpty()) return true;
    while (!scan.isEmpty() && batch.size() < 48) batch.add(scan.removeFirst());
    var positions = List.copyOf(batch);
    // getChunkFuture blocks if called on the server thread. Off-thread Minecraft enqueues
    // the requests on its own main-thread executor and returns unblocked futures.
    replies =
        CompletableFuture.supplyAsync(
            () -> {
              var results = new ArrayList<CompletableFuture<?>>();
              for (var p : positions)
                try {
                  results.add((CompletableFuture<?>) future.invoke(cache, p.x, p.z, status, true));
                } catch (Exception e) {
                  throw new CompletionException(e);
                }
              return results;
            },
            task.a.workers);
    return false;
  }

  void inspect(Chunk c) throws IOException {
    for (var structure : c.getStructures()) {
      String id = structure.getStructure().getKey().toString();
      if (!id.startsWith("minecraft:") && !id.startsWith("structory:")) continue;
      var pieces = structure.getPieces();
      if (pieces.isEmpty() || !seen.add(id + structure.getBoundingBox())) continue;
      if (pieces.size() > 1024) throw new IOException("Too many structure pieces");
      List<Area> accepted = new ArrayList<>();
      boolean outside = false;
      for (var piece : pieces) {
        BoundingBox b = piece.getBoundingBox();
        int x = (int) b.getMinX() - origin.x(), z = (int) b.getMinZ() - origin.z();
        int ex = (int) b.getMaxX() - origin.x(), ez = (int) b.getMaxZ() - origin.z();
        if (x < 2 || z < 2 || ex >= n - 2 || ez >= n - 2) {
          outside = true;
          break;
        }
        // No cut-off buildings or foundations floating over the artificial shoreline.
        int low = Math.max(-63, (int) b.getMinY() - 4), high = Math.min(319, (int) b.getMaxY() + 3);
        if (low > high) {
          outside = true;
          break;
        }
        for (int p = x; p <= ex && !outside; p += Math.max(1, (ex - x) / 3))
          for (int q = z; q <= ez; q += Math.max(1, (ez - z) / 3)) {
            if (!suitable(relief, task.raw, p, q, high)) {
              outside = true;
              break;
            }
          }
        if (outside) break;
        accepted.add(new Area(x - 1, low, z - 1, ex + 1, high, ez + 1));
      }
      if (outside) continue;
      for (var box : accepted) split(box);
      generated++;
      task.a.getLogger().info("Verified structure " + id + " · pieces=" + accepted.size());
    }
  }

  // A well or foundation can be below sea level even on a dry island. Check the
  // actual vertical change and distance to land, not the height of every block.
  static boolean suitable(Relief relief, byte[] raw, int x, int z, int high) {
    int n = relief.n, i = z * n + x, h = relief.height(i);
    if (high >= 62 && Math.abs(h - ((raw[2 * i] & 255) - 32)) > 4) return false;
    if (h >= 0) return true;
    for (int dz = -20; dz <= 20; dz++) {
      if (z + dz < 0 || z + dz >= n) continue;
      int reach = (int) Math.sqrt(400 - dz * dz);
      for (int dx = Math.max(-x, -reach); dx <= Math.min(reach, n - 1 - x); dx++)
        if (relief.height(i + dz * n + dx) >= 0) return true;
    }
    return false;
  }

  void split(Area box) throws IOException {
    for (int x = box.x >> 4; x <= (box.endX >> 4); x++)
      for (int z = box.z >> 4; z <= (box.endZ >> 4); z++) {
        var list = patches.computeIfAbsent(new Pos(x, z), k -> new ArrayList<>());
        Area part =
            new Area(
                Math.max(x * 16, box.x),
                box.y,
                Math.max(z * 16, box.z),
                Math.min(x * 16 + 15, box.endX),
                box.endY,
                Math.min(z * 16 + 15, box.endZ));
        for (int i = list.size() - 1; i >= 0; i--) {
          var other = list.get(i);
          if (other.endY + 2 >= part.y && other.y <= part.endY + 2) {
            part = part.join(list.remove(i));
            i = list.size();
          }
        }
        list.add(part);
      }
    if (patches.size() > 1536) throw new IOException("Structure chunk budget");
  }

  void prepare() throws IOException {
    long volume = 0;
    for (var areas : patches.values())
      for (var a : areas) {
        int height = a.endY - a.y + 1;
        volume += (long) height * (a.endX - a.x + 1) * (a.endZ - a.z + 1);
        if (volume > 8_000_000L) throw new IOException("Structure volume budget");
        if (a.endY >= 61)
          for (int z = Math.max(0, a.z - 3); z <= Math.min(n - 1, a.endZ + 3); z++)
            reserved.set(z * n + Math.max(0, a.x - 3), z * n + Math.min(n, a.endX + 4));
        for (int y = a.y; y <= a.endY; y += 40)
          capture.add(new Area(a.x, y, a.z, a.endX, Math.min(y + 39, a.endY), a.endZ));
      }
    nextWindow();
  }

  // Keep a small window of complete source chunks pinned, even on a 2000 x 2000 island.
  void nextWindow() {
    Set<Pos> need = new LinkedHashSet<>();
    while (!capture.isEmpty() && window.size() < 32) {
      var a = capture.remove();
      window.add(a);
      for (int x = (origin.x() + a.x) >> 4; x <= (origin.x() + a.endX) >> 4; x++)
        for (int z = (origin.z() + a.z) >> 4; z <= (origin.z() + a.endZ) >> 4; z++)
          need.add(new Pos(x, z));
    }
    full.addAll(need);
  }

  boolean load(boolean inspect) throws Exception {
    for (var it = loading.entrySet().iterator(); it.hasNext(); ) {
      var entry = it.next();
      if (!entry.getValue().isDone()) continue;
      var chunk = (Chunk) entry.getValue().join();
      if (inspect) {
        inspect(chunk);
        if (tickets.remove(chunk)) chunk.removePluginChunkTicket(task.a);
      }
      it.remove();
    }
    while (!full.isEmpty() && loading.size() < (Claims.PAPER == null ? 1 : 6)) {
      var p = full.removeFirst();
      CompletableFuture<?> f =
          Claims.PAPER == null
              ? CompletableFuture.completedFuture(source.getChunkAt(p.x, p.z))
              : (CompletableFuture<?>) Claims.PAPER.invoke(source, p.x, p.z, true);
      loading.put(
          p,
          f.thenApply(
              obj -> {
                if (!Bukkit.isPrimaryThread() || !(obj instanceof Chunk chunk))
                  throw new IllegalStateException("Source chunk");
                if (!closed && chunk.addPluginChunkTicket(task.a)) tickets.add(chunk);
                return chunk;
              }));
    }
    return loading.isEmpty();
  }

  boolean tick() throws Exception {
    if (System.nanoTime() > until) throw new IOException("Structure timeout");
    switch (stage) {
      case 0 -> {
        open();
        stage++;
      }
      case 1 -> {
        if (discover()) stage++;
      }
      case 2 -> {
        if (load(true)) {
          release();
          prepare();
          stage++;
        }
      }
      case 3 -> {
        if (load(false)) stage++;
      }
      case 4 -> {
        if (window.isEmpty()) {
          release();
          if (capture.isEmpty()) return true;
          nextWindow();
          stage = 3;
          return false;
        }
        var a = window.remove();
        plan.capture(
            source,
            origin.x(),
            origin.z(),
            a.x,
            a.y,
            a.z,
            a.endX - a.x + 1,
            a.endY - a.y + 1,
            a.endZ - a.z + 1);
      }
    }
    return false;
  }

  void release() {
    for (var c : tickets) c.removePluginChunkTicket(task.a);
    tickets.clear();
  }

  void close() {
    if (closed) return;
    closed = true;
    if (source == null || source == task.a.world() || !source.getName().equals(name)) return;
    release();
    var folder = source.getWorldFolder().toPath().toAbsolutePath().normalize();
    if (!Bukkit.unloadWorld(source, false)) {
      task.a.getLogger().warning("Could not unload temporary source " + name);
      return;
    }
    Path root = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
    if (!folder.equals(root.resolve(name))
        && !folder.equals(
            root.resolve(task.a.worldName).resolve("dimensions/minecraft").resolve(name))) return;
    if (task.a.isEnabled())
      task.a.workers.execute(
          () -> {
            try (var entries = Files.walk(folder)) {
              for (var p : entries.sorted(Comparator.reverseOrder()).toList())
                Files.deleteIfExists(p);
            } catch (IOException e) {
              task.a.getLogger().warning("Retained temporary source " + name);
            }
          });
  }
}
