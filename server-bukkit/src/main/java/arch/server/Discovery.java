package arch.server;

import static arch.server.Archipelago.require;
import static arch.server.Ocean.*;

import arch.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;

final class Discovery {
  final Archipelago a;
  final Map<UUID, Job> jobs = new LinkedHashMap<>();

  Discovery(Archipelago app) {
    a = app;
  }

  record Area(int x, int z, int radius) {}

  void resume() {
    World w = a.world();
    int[] old = a.db.jobs.get(w.getUID());
    if (old != null) start(w, old[0], old[1], old[2], true);
  }

  void start(World w, int x, int z, int r, boolean resume) {
    var rest = resume ? a.db.areas.getOrDefault(w.getUID(), List.of()) : List.<Area>of();
    launch(w, new Area(x, z, r), rest, resume);
  }

  void prepare() {
    World w = a.world();
    List<Area> plan;
    if (w.getSeed() == 42L) {
      plan =
          List.of(
              new Area(384, 1824, 8),
              new Area(-1584, -504, 7),
              new Area(-912, 2352, 7),
              new Area(-2544, 1056, 9));
    } else {
      var spawn = w.getSpawnLocation();
      int x = spawn.getBlockX(), z = spawn.getBlockZ();
      plan =
          List.of(
              new Area(x, z, 8),
              new Area(x + 512, z, 8),
              new Area(x - 512, z, 8),
              new Area(x, z + 512, 8),
              new Area(x, z - 512, 8));
    }
    int budget = a.getConfig().getInt("scan.disk-mib", 320);
    if (plan.stream().mapToLong(this::estimate).sum() > budget * 1048576L)
      throw new IllegalStateException("SCAN_LIMIT");
    for (Area area : plan) validate(w, area);
    launch(w, plan.getFirst(), plan.subList(1, plan.size()), false);
  }

  long estimate(Area area) {
    long side = 2L * area.radius + 1;
    return side * side * 65536L;
  }

  void validate(World w, Area area) {
    if (area.radius < 1
        || area.radius > Math.min(63, a.getConfig().getInt("scan.max-radius", 32))
        || estimate(area) > 1048576L * a.getConfig().getInt("scan.disk-mib", 320)
        || Math.abs((long) area.x) >= 29995000
        || Math.abs((long) area.z) >= 29995000) throw new IllegalStateException("SCAN_LIMIT");
    var border = w.getWorldBorder();
    int extent = area.radius * 16;
    int x = (area.x >> 4) * 16, z = (area.z >> 4) * 16;
    if (!border.isInside(new Location(w, x - extent, 64, z - extent))
        || !border.isInside(new Location(w, x + extent + 15, 64, z + extent + 15)))
      throw new IllegalStateException("SCAN_BORDER");
  }

  void launch(World w, Area area, List<Area> rest, boolean resume) {
    require(w == a.world());
    if (a.imports.busy() || a.landing.busy() || !jobs.isEmpty())
      throw new IllegalStateException("BUSY");
    validate(w, area);
    int x = area.x, z = area.z, r = area.radius;
    Job j = new Job(w, x, z, r, (2 * r + 1) * 16, List.copyOf(rest));
    jobs.put(j.uid, j);
    a.db.write(
        () -> {
          if (resume) {
            for (var bytes : a.db.tiles(j.uid, j.dim)) j.apply(j.pos++, bytes);
            j.done = j.pos;
          } else {
            a.db.sql("DELETE FROM tiles WHERE world=? AND dimension=?", j.uid, j.dim);
            a.db.sql("INSERT OR REPLACE INTO scan_jobs VALUES(?,?,?,?,?)", j.uid, j.dim, x, z, r);
            a.db.sql("DELETE FROM scan_queue WHERE world=?", j.uid);
            int index = 0;
            for (Area next : j.rest)
              a.db.sql(
                  "INSERT INTO scan_queue VALUES(?,?,?,?,?)",
                  j.uid,
                  index++,
                  next.x,
                  next.z,
                  next.radius);
          }
        },
        () -> j.ready = true);
  }

  void stop(World w) {
    var j = jobs.remove(w.getUID());
    if (j != null) j.clear();
  }

  void tick() {
    for (Job job : List.copyOf(jobs.values())) {
      try {
        job.tick();
      } catch (Exception e) {
        job.fail(e);
      }
    }
  }

  String status() {
    return jobs.values().stream()
            .map(
                j ->
                    j.dim
                        + " "
                        + j.done
                        + "/"
                        + j.total
                        + " "
                        + (j.done * 1000L / Math.max(1, System.currentTimeMillis() - j.started))
                        + " chunks/s · queued="
                        + j.rest.size())
            .toList()
            .toString()
        + " islands="
        + a.ocean.all.size()
        + " free="
        + a.ocean.all.values().stream().filter(Island::free).count();
  }

  final class Job {
    final World w;
    final UUID uid;
    final String dim;
    final long seed;
    final long started = System.currentTimeMillis();
    final Survey.Grid grid;
    final int width, total, sea, max;
    final Map<Integer, byte[]> batch = new HashMap<>();
    boolean ready, finishing;
    int done, pos;

    final List<Area> rest;

    Job(World w, int x, int z, int r, int n, List<Area> rest) {
      this.rest = rest;
      this.w = w;
      uid = w.getUID();
      dim = dim(w);
      seed = w.getSeed();
      max = w.getMaxHeight() - 1;
      sea = w.getSeaLevel();
      width = n / 16;
      total = width * width;
      grid = new Survey.Grid(((x >> 4) - r) * 16, ((z >> 4) - r) * 16, n);
    }

    void clear() {
      a.db.write(
          () -> {
            a.db.sql("DELETE FROM scan_queue WHERE world=?", uid);
            a.db.sql("DELETE FROM scan_jobs WHERE world=? AND dimension=?", uid, dim);
            a.db.sql("DELETE FROM tiles WHERE world=? AND dimension=?", uid, dim);
          },
          null);
    }

    boolean current() {
      return jobs.get(uid) == this;
    }

    void fail(Exception ex) {
      if (current()) {
        a.getLogger().warning("Scan stopped " + dim + " " + ex);
        stop(w);
      }
    }

    void tick() throws Exception {
      if (!ready || finishing || a.db.congested()) return;
      if (Claims.PAPER == null && a.ticks % 10 != 0) return;
      if (done == total) {
        finishing = true;
        a.workers.execute(
            () -> {
              try {
                var found = grid.find(uid, dim, seed, Packs.PROFILE.fingerprint(), minArea);
                a.main(() -> publish(found));
              } catch (Exception e) {
                a.main(() -> fail(e));
              }
            });
        return;
      }
      int per = Math.clamp(a.getConfig().getInt("scan.overworld-per-tick", 1), 1, 4);
      long deadline = System.nanoTime() + a.budget * 1000000L;
      for (int k = 0;
          k < per && pos < total && pos - done < 8 && System.nanoTime() < deadline;
          k++) {
        int idx = pos++, cx = (grid.x >> 4) + idx % width, cz = (grid.z >> 4) + idx / width;
        if (Claims.PAPER == null) {
          capture(w.getChunkAt(cx, cz), idx);
          break;
        }
        var future = (CompletableFuture<?>) Claims.PAPER.invoke(w, cx, cz, true);
        future.whenComplete(
            (c, e) ->
                a.main(
                    () -> {
                      if (!current()) return;
                      try {
                        if (c == null) throw new IOException("Missing chunk " + cx + "," + cz, e);
                        capture((Chunk) c, idx);
                      } catch (Exception ex) {
                        fail(ex);
                      }
                    }));
      }
    }

    final int minArea = Math.max(16, a.getConfig().getInt("scan.min-area", 128));

    void capture(Chunk chunk, int idx) {
      ChunkSnapshot shot = chunk.getChunkSnapshot(true, true, false);
      a.workers.execute(
          () -> {
            try {
              byte[] bytes = sample(shot, sea, max);
              a.main(
                  () -> {
                    if (!current()) return;
                    try {
                      apply(idx, bytes);
                      done++;
                      batch.put(idx, bytes);
                      if (batch.size() >= 16 || done == total) {
                        var copy = Map.copyOf(batch);
                        batch.clear();
                        a.db.write(
                            () -> {
                              for (var e : copy.entrySet())
                                a.db.sql(
                                    "INSERT OR REPLACE INTO tiles VALUES(?,?,?,?)",
                                    uid,
                                    dim,
                                    e.getKey(),
                                    e.getValue());
                            },
                            null);
                      }
                      if (done % 256 == 0) a.getLogger().info(status());
                    } catch (Exception e) {
                      fail(e);
                    }
                  });
            } catch (Exception ex) {
              a.main(() -> fail(ex));
            }
          });
    }

    void apply(int idx, byte[] bytes) throws IOException {
      var in = new DataInputStream(new ByteArrayInputStream(bytes));
      for (int v = 0; v < 256; v++) {
        int x = (idx % width) * 16 + v % 16, z = (idx / width) * 16 + v / 16, p = z * grid.n + x;
        grid.y[p] = in.readShort();
        grid.colors[p] = in.readByte();
        if (in.readBoolean()) grid.safe.set(p);
        if (x % 4 == 0 && z % 4 == 0) grid.biomes[(z / 4) * (grid.n / 4) + x / 4] = in.readUTF();
      }
    }

    void publish(List<Survey> found) {
      if (!current()) return;
      int count = 0;
      for (var s : found) {
        if (a.ocean.all.size() >= 4096) break;
        var prior = a.ocean.all.get(s.id());
        if (prior != null && !prior.free() && !prior.state.equals("RESEARCH")
            || a.ocean.conflict(s, s.id(), 2 * a.buffer)) continue;
        var i = new Island(SYSTEM, s, "FREE");
        if (prior != null) i.name = prior.name;
        if (!w.getWorldBorder().isInside(new Location(w, s.x(), s.sy(), s.z()))
            || !w.getWorldBorder()
                .isInside(new Location(w, s.x() + s.span(), s.sy(), s.z() + s.span()))) continue;
        a.ocean.register(i);
        a.db.checkpoint(i, i.state, 0, "", null, null);
        count++;
      }
      a.getLogger()
          .info(
              "Survey complete "
                  + status()
                  + " candidates="
                  + found.size()
                  + " accepted="
                  + count
                  + " ms="
                  + (System.currentTimeMillis() - started));
      if (rest.isEmpty()) {
        stop(w);
        var candidate =
            a.ocean.all.values().stream()
                .filter(Island::free)
                .max(Comparator.comparingInt(i -> i.survey.area()));
        String notice =
            candidate.isEmpty()
                ? "No free islands. Try /arch islands scan overworld 10 <x> <z>"
                : a.ocean.starter() == null
                    ? "Review /arch islands list · Starter candidate /arch starter set "
                        + candidate.get().id
                    : "Catalogue ready · /arch islands list";
        a.getLogger().info(notice);
        for (var player : Bukkit.getOnlinePlayers())
          if (player.hasPermission("archipelago.admin.worldgen")) player.sendMessage(notice);
      } else {
        // The next job replaces the previous job and its tiles in a single transaction.
        jobs.remove(uid);
        try {
          launch(w, rest.getFirst(), rest.subList(1, rest.size()), false);
        } catch (RuntimeException ex) {
          clear();
          a.getLogger().warning("Scan queue stopped " + ex.getMessage());
        }
      }
      a.invalidate();
    }
  }

  static int color(String name) {
    if (name.contains("LEAVES")) return 5;
    if (name.contains("WARPED")) return 10;
    if (name.contains("CRIMSON") || name.contains("WART")) return 9;
    if (name.contains("SOUL")) return 11;
    if (name.contains("BASALT") || name.contains("BLACKSTONE")) return 8;
    if (name.contains("SNOW") || name.contains("ICE")) return 4;
    if (name.contains("SAND")) return 2;
    if (name.contains("STONE") || name.contains("GRAVEL")) return 3;
    if (name.contains("DIRT") || name.contains("PODZOL")) return 6;
    if (name.contains("TERRACOTTA")) return 13;
    return 1;
  }

  static byte[] sample(ChunkSnapshot shot, int sea, int max) throws Exception {
    var bytes = new ByteArrayOutputStream();
    var out = new DataOutputStream(bytes);
    for (int z = 0; z < 16; z++)
      for (int x = 0; x < 16; x++) {
        int h = Math.min(max - 2, shot.getHighestBlockYAt(x, z) + 1), c = -1, cover = 0;
        boolean safe = false;
        for (; h >= sea - 1; h--) {
          var m = shot.getBlockType(x, h, z);
          if (m.isAir()) continue;
          if (m == Material.WATER) {
            c = 0;
            break;
          }
          String name = m.name();
          if (name.endsWith("_LEAVES")
              || name.endsWith("_LOG")
              || name.endsWith("_STEM")
              || name.contains("WART_BLOCK")) {
            cover = color(name);
            continue;
          }
          if (!m.isSolid()) continue;
          c = cover == 0 ? color(name) : cover;
          safe =
              m.isOccluding()
                  && !Journey.danger(m)
                  && shot.getBlockType(x, h + 1, z).isAir()
                  && shot.getBlockType(x, h + 2, z).isAir();
          break;
        }
        out.writeShort(h);
        out.writeByte(c);
        out.writeBoolean(safe);
        if (x % 4 == 0 && z % 4 == 0)
          out.writeUTF(shot.getBiome(x, Math.max(h, sea), z).getKey().getKey());
      }
    return bytes.toByteArray();
  }
}
