package arch.server;

import static arch.Atoll.*;
import static arch.server.Archipelago.*;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.block.data.type.Leaves;

/** One bounded import. Keep the 6x6 chunks ticketed until the registry commits. */
final class Landing {
  final Archipelago a;
  final Path journal;
  final Map<UUID, Long> retry = new HashMap<>();
  final List<Chunk> pinned = new ArrayList<>();
  final int[] floor = new int[N * N];
  Atoll plan;
  UUID owner;
  String name;
  int x, z, sea, next, tries, chunk, pos, decor;
  long began;
  CompletableFuture<?> pending;
  boolean building, committing, halt;
  Ocean.Island result;

  Landing(Archipelago app) {
    a = app;
    // Seed 42 has a deep-water basin at the ninth spiral position.
    next = Math.clamp(a.getConfig().getInt("transfer.next-site", 9), 0, 10000000);
    journal = a.getDataFolder().toPath().resolve("landing-v1.bin");
  }

  boolean busy() {
    return owner != null;
  }

  boolean inside(Location l) {
    return busy()
        && l != null
        && l.getWorld() == a.world()
        && l.getBlockX() >= x - 2
        && l.getBlockX() < x + N + 2
        && l.getBlockZ() >= z - 2
        && l.getBlockZ() < z + N + 2;
  }

  int cfg(String k, int fallback, int low, int high) {
    return Math.clamp(a.getConfig().getInt("transfer." + k, fallback), low, high);
  }

  void start(Player p, Wire w) {
    perm(p, "claim");
    perm(p, "journey");
    require(a.getConfig().getBoolean("transfer.enabled", true) && w.fields().size() == 5);
    submit(
        p,
        Long.parseLong(w.get(0)),
        Integer.parseInt(w.get(1)),
        Integer.parseInt(w.get(2)),
        w.get(3),
        w.get(4));
  }

  void submit(Player p, long seed, int style, int size, String data, String label) {
    UUID u = p.getUniqueId();
    if (busy() || a.claims.active != null || a.journey.locked(u) || !a.discovery.jobs.isEmpty())
      throw new IllegalStateException("BUSY");
    if (!a.claims.rights(p).time() && a.claims.next(u) > System.currentTimeMillis())
      throw new IllegalStateException("COOLDOWN");
    require(a.ocean.all.size() < 4096 && !Files.exists(journal));
    if (retry.getOrDefault(u, 0L) > System.currentTimeMillis())
      throw new IllegalStateException("BUSY");
    retry.values().removeIf(t -> t <= System.currentTimeMillis());
    retry.put(u, System.currentTimeMillis() + 30000);
    name = clean(label, 32);
    plan = Atoll.verify(seed, style, size, data);
    a.db.log("LANDING " + u + " " + seed + " " + style + " " + size);
    owner = u;
    began = a.ticks;
    tries = 0;
    sea = a.world().getSeaLevel();
    a.session(u).token = null;
    seek();
  }

  void seek() {
    release();
    if (++tries > cfg("attempts", 24, 1, 80)) {
      a.getConfig().set("transfer.next-site", next);
      a.saveConfig();
      fail("NO_OCEAN");
      return;
    }
    int k = next++, spacing = cfg("spacing", 256, 160, 2048);
    double angle = k * 2.39996323;
    x = ((320 + (int) (Math.cos(angle) * Math.sqrt(k) * spacing)) >> 4 << 4) - 48;
    z = ((256 + (int) (Math.sin(angle) * Math.sqrt(k) * spacing)) >> 4 << 4) - 48;
    var w = a.world();
    var box = new Spec.Box(x, z, N);
    if (!w.getWorldBorder().isInside(new Location(w, x, sea, z))
        || !w.getWorldBorder().isInside(new Location(w, x + N, sea, z + N))
        || a.ocean.all.values().stream().anyMatch(i -> i.box.gap(box) < 48)
        || w.getPlayers().stream().anyMatch(p -> near(p.getLocation()))) {
      seek();
      return;
    }
    chunk = 0;
    pos = 0;
    decor = 0;
  }

  boolean near(Location l) {
    return Math.abs(l.getBlockX() - x - 48) < 72 && Math.abs(l.getBlockZ() - z - 48) < 72;
  }

  void release() {
    for (Chunk c : pinned) c.removePluginChunkTicket(a);
    pinned.clear();
    pending = null;
  }

  void reset() {
    release();
    plan = null;
    owner = null;
    result = null;
    building = committing = halt = false;
  }

  void fail(String error) {
    a.getLogger().warning("Island transfer " + error + " after " + tries + " sites");
    if (owner != null) a.tell(owner, "ERROR", error);
    if (building) {
      halt = true;
      return;
    }
    reset();
  }

  void snapshot() throws Exception {
    Path tmp = journal.resolveSibling("landing.tmp");
    try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
      out.writeUTF(a.world().getUID().toString());
      out.writeUTF(owner.toString());
      out.writeUTF(name);
      out.writeLong(plan.seed);
      out.writeInt(plan.style);
      out.writeInt(plan.size);
      out.writeInt(x);
      out.writeInt(z);
      out.writeInt(sea);
      for (int h : floor) out.writeInt(h);
    }
    Files.move(tmp, journal, StandardCopyOption.ATOMIC_MOVE);
    building = true;
  }

  void resume() throws IOException {
    if (!Files.exists(journal)) return;
    try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(journal)))) {
      require(in.readUTF().equals(a.world().getUID().toString()));
      owner = UUID.fromString(in.readUTF());
      name = in.readUTF();
      plan = new Atoll(in.readLong(), in.readInt(), in.readInt());
      x = in.readInt();
      z = in.readInt();
      sea = in.readInt();
      require(sea == a.world().getSeaLevel());
      for (int i = 0; i < floor.length; i++) {
        floor[i] = in.readInt();
        require(floor[i] < sea && floor[i] >= sea - 65);
      }
    }
    if (a.ocean.all.values().stream()
        .anyMatch(i -> i.survey.sx() == x + 48 && i.survey.sz() == z + 48 && i.published())) {
      Files.delete(journal);
      reset();
      return;
    }
    building = true;
    a.getLogger().info("Resuming island transfer");
  }

  static boolean water(Material m) {
    return switch (m) {
      case WATER, KELP, KELP_PLANT, SEAGRASS, TALL_SEAGRASS -> true;
      default -> false;
    };
  }

  boolean check(int i) {
    World w = a.world();
    int px = x + i % N, pz = z + i / N;
    if (w.getHighestBlockYAt(px, pz, HeightMap.WORLD_SURFACE) != sea - 1) return false;
    int h = w.getHighestBlockYAt(px, pz, HeightMap.OCEAN_FLOOR);
    if (h > sea - 5 || h < sea - 65) return false;
    switch (w.getBlockAt(px, h, pz).getType()) {
      case SAND,
          GRAVEL,
          STONE,
          ANDESITE,
          GRANITE,
          DIORITE,
          CLAY,
          DIRT,
          SANDSTONE,
          TUFF,
          DEEPSLATE,
          MUD,
          CALCITE,
          COAL_ORE,
          IRON_ORE,
          COPPER_ORE -> {}
      default -> {
        return false;
      }
    }
    floor[i] = h;
    for (int y = sea - 1; y > h; y--) if (!water(w.getBlockAt(px, y, pz).getType())) return false;
    return true;
  }

  void tick() {
    if (!busy() || halt) return;
    try {
      if (committing) {
        if (result.published()) {
          Files.deleteIfExists(journal);
          a.getLogger()
              .info(
                  "Transfer complete "
                      + result.id
                      + " at "
                      + (x + 48)
                      + ","
                      + (z + 48)
                      + " after "
                      + tries
                      + " sites");
          reset();
        } else if (a.claims.active == null) fail("NO_SAFE_LOCATION");
        return;
      }
      World w = a.world();
      if (!building && a.ticks - began > 4800) {
        fail("NO_OCEAN");
        return;
      }
      if (chunk < 36) {
        int n = chunk == 0 ? 21 : chunk == 21 ? 0 : chunk;
        int cx = (x >> 4) + n % 6, cz = (z >> 4) + n / 6;
        if (pending == null)
          pending =
              Claims.PAPER == null
                  ? CompletableFuture.completedFuture(w.getChunkAt(cx, cz))
                  : (CompletableFuture<?>) Claims.PAPER.invoke(w, cx, cz, true);
        if (!pending.isDone()) return;
        Chunk c = (Chunk) pending.join();
        pending = null;
        c.addPluginChunkTicket(a);
        pinned.add(c);
        if (!building
            && (c.getTileEntities().length > 0
                || c.getInhabitedTime() > 1200
                || chunk == 0
                    && (!check(48 * N + 48)
                        || !w.getBiome(x + 48, sea, z + 48).getKey().getKey().contains("ocean")))) {
          seek();
          return;
        }
        chunk++;
        return;
      }
      long until = System.nanoTime() + a.budget * 1000000L;
      if (!building) {
        for (int j = 0; j < 512 && pos < N * N && System.nanoTime() < until; j++)
          if (!check(pos++)) {
            seek();
            return;
          }
        if (pos == N * N) {
          if (w.getPlayers().stream().anyMatch(p -> near(p.getLocation()))) {
            seek();
            return;
          }
          pos = 0;
          snapshot();
          a.getConfig().set("transfer.next-site", next);
          a.saveConfig();
          a.getLogger().info("Ocean approved " + (x + 48) + "," + (z + 48) + " site " + tries);
        }
        return;
      }
      int budget = cfg("blocks-per-tick", 1600, 128, 4096);
      while (pos < N * N && budget > 0 && System.nanoTime() < until) budget -= fill(pos++);
      while (pos == N * N && decor < N * N && budget > 0 && System.nanoTime() < until) {
        if (plan.tree(decor)) {
          tree(decor);
          budget -= 100;
        }
        decor++;
      }
      if (decor == N * N) {
        var s =
            plan.map(
                w.getUID(),
                w.getSeed(),
                Packs.PROFILE.fingerprint(),
                x,
                z,
                sea,
                w.getBiome(x + 48, sea, z + 48).getKey().getKey());
        require(!a.ocean.conflict(s, s.id(), 2 * a.buffer));
        result = new Ocean.Island(Ocean.SYSTEM, s, "FREE");
        result.name = name;
        a.safe(result);
        a.ocean.register(result);
        a.claims.start(
            UUID.randomUUID(), new Claims.Permit(owner, false, true, Set.of()), s.spec(), null);
        a.claims.active.random = true;
        committing = true;
      }
    } catch (Exception e) {
      a.getLogger().log(java.util.logging.Level.WARNING, "Transfer failed", e);
      fail("TRANSFER_FAILED");
    }
  }

  int fill(int i) {
    int px = x + i % N, pz = z + i / N, h = plan.bed(i, sea, floor[i]);
    if (h <= floor[i]) return 1;
    var w = a.world();
    for (int y = floor[i] + 1; y <= h; y++) {
      Material m =
          y < h - 3 || plan.rock(i)
              ? Material.STONE
              : plan.sand(i)
                  ? (y < h - 1 ? Material.SANDSTONE : Material.SAND)
                  : y < h ? Material.DIRT : Material.GRASS_BLOCK;
      w.getBlockAt(px, y, pz).setType(m, false);
    }
    for (int y = h + 1; y < sea; y++) {
      var b = w.getBlockAt(px, y, pz);
      if (b.getType() != Material.WATER) b.setType(Material.WATER, false);
    }
    return h - floor[i];
  }

  void tree(int i) {
    var w = a.world();
    int px = x + i % N, pz = z + i / N, h = sea + plan.height(i);
    Material wood = plan.style == 2 ? Material.JUNGLE_LOG : Material.OAK_LOG;
    Leaves leaves =
        (Leaves) (plan.style == 2 ? Material.JUNGLE_LEAVES : Material.OAK_LEAVES).createBlockData();
    for (int dy = 3; dy <= 6; dy++)
      for (int dx = -2; dx <= 2; dx++)
        for (int dz = -2; dz <= 2; dz++) {
          if (Math.abs(dx) + Math.abs(dz) > (dy == 6 ? 1 : dy == 5 ? 2 : 3)) continue;
          var b = w.getBlockAt(px + dx, h + dy, pz + dz);
          if (b.getType().isAir()) {
            leaves.setDistance(Math.max(1, Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - 5)));
            b.setBlockData(leaves, false);
          }
        }
    for (int y = h + 1; y <= h + 5; y++) w.getBlockAt(px, y, pz).setType(wood, false);
  }
}
