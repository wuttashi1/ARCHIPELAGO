package arch.server;

import static arch.server.Archipelago.*;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.world.WorldInitEvent;

/** Bounded surface uploads. Only the server allocates sites and assigns ownership. */
final class Imports implements Listener {
  final Archipelago a;
  final Shelf shelf;
  final Regenerator generator;
  final ArrayDeque<Shelf.Field> recover = new ArrayDeque<>();
  final Map<UUID, Long> cooldown = new HashMap<>();
  UUID owner, token;
  Spec spec;
  Ledger.Request approval;
  int offset, until, deadline, surfaceLength;
  LandingPlan direct;
  byte[] bytes, raw;
  Relief.Origin origin;
  StructureSurvey surveyor;
  Blueprints structures;

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void isolate(org.bukkit.event.player.PlayerTeleportEvent event) {
    if (surveyor != null && event.getTo() != null && event.getTo().getWorld() == surveyor.source)
      event.setCancelled(true);
  }

  boolean sealing, working;
  Shelf.Field active;
  Runnable publication;
  CompletableFuture<?> chunk;
  Chunk spawn;

  Imports(Archipelago app) throws Exception {
    a = app;
    shelf = new Shelf(a.getDataFolder().toPath());
    Path root = Bukkit.getWorldContainer().toPath().resolve(a.worldName);
    oceanMode = Files.isRegularFile(root.resolve(".arch-ocean"));
    generator = new Regenerator(this);
    if (oceanMode
        && a.db.worldId == null
        && Files.isRegularFile(root.resolve("level.dat"))
        && shelf.fields.isEmpty()) throw new IOException("Ocean mode requires a new level");
    for (var f : shelf.fields)
      if (!a.ocean.all.containsKey(f.survey().id())) {
        if (oceanMode && f.owner().equals(Ocean.SYSTEM)) registerCenter(f);
        else recover.add(f);
      }
  }

  final boolean oceanMode;

  void registerCenter(Shelf.Field field) {
    var i = new Ocean.Island(Ocean.SYSTEM, field.survey(), "STARTER");
    i.name = field.spec().name();
    a.ocean.register(i);
    a.db.checkpoint(i, "STARTER", 0, "", null, null);
  }

  void install(World w) {
    if (oceanMode) {
      shelf.sea = w.getUID();
      if (a.db.worldId == null && a.ocean.all.isEmpty()) {
        try {
          int side = a.getConfig().getInt("starter-island.size", 1000);
          var r = terrain(Spec.basic(w.getSeed(), side, "Центральный"));
          var s =
              r.map(w.getUID(), w.getSeed(), Packs.PROFILE.fingerprint(), -side / 2, -side / 2, 63);
          registerCenter(shelf.commit(shelf.store(r, s, Ocean.SYSTEM, null), s.id()));
        } catch (Exception e) {
          throw new IllegalStateException("Central island initialization", e);
        }
      }
    }
    if (!w.getPopulators().contains(shelf)) w.getPopulators().add(shelf);
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void init(WorldInitEvent event) {
    World w = event.getWorld();
    if (w.getEnvironment() == World.Environment.NORMAL
        && (w.getKey().toString().equals("minecraft:overworld") || w.getName().equals(a.worldName)))
      install(w);
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void generated(org.bukkit.event.world.ChunkPopulateEvent event) {
    shelf.finish(event.getChunk());
  }

  void startup() {
    World w = a.world();
    if (oceanMode && !w.getUID().equals(shelf.sea))
      throw new IllegalStateException("Missing ocean initialization for " + w.getName());
    if (oceanMode && a.ocean.starter() != null) {
      var s = a.ocean.starter().survey;
      if (w.getSpawnLocation().getBlockY() != s.sy()
          || w.getSpawnLocation().getBlockX() != s.sx()
          || w.getSpawnLocation().getBlockZ() != s.sz()) w.setSpawnLocation(s.sx(), s.sy(), s.sz());
      a.getLogger()
          .info(
              "Central island · "
                  + s.span()
                  + " x "
                  + s.span()
                  + " · "
                  + s.sx()
                  + " "
                  + s.sy()
                  + " "
                  + s.sz()
                  + " · "
                  + s.area()
                  + " m2");
    }
    if (!w.getPopulators().contains(shelf)) w.getPopulators().add(shelf);
    for (var f : shelf.fields)
      require(f.survey().world().equals(w.getUID()) && w.getSeed() == f.survey().seed());
    for (var island : a.ocean.all.values())
      if (island.survey.revision() < 0)
        require(shelf.fields.stream().anyMatch(f -> f.survey().id().equals(island.id)));
  }

  boolean busy() {
    return owner != null || !recover.isEmpty();
  }

  boolean locked(Location l) {
    return active != null
        && l != null
        && l.getWorld() == a.world()
        && active.covers(l.getBlockX(), l.getBlockZ());
  }

  String sizes(Player p) {
    var permit = a.claims.rights(p);
    List<String> list = new ArrayList<>();
    for (int n : Spec.SIZES) if (allowed(permit, n)) list.add("" + n);
    return String.join(",", list);
  }

  boolean allowed(Claims.Permit rights, int n) {
    return rights.size()
        || n <= a.claims.limit(rights.uid())
        || rights.sizes().contains(n)
        || a.db.player(rights.uid()).grants.contains(n);
  }

  Ledger.Request check(Player p, Spec s) {
    perm(p, "claim");
    perm(p, "journey");
    var rights = a.claims.rights(p);
    if (!rights.time() && a.claims.next(p.getUniqueId()) > System.currentTimeMillis())
      throw new IllegalStateException("COOLDOWN");
    if (allowed(rights, s.size())) return null;
    return a.db.requests.values().stream()
        .filter(
            r ->
                r.owner().equals(p.getUniqueId())
                    && r.status().equals("APPROVED")
                    && r.spec().equals(s)
                    && System.currentTimeMillis() - r.changed() < 2592000000L)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("APPROVAL_NEEDED"));
  }

  List<String> receive(Player p, Wire w) {
    var u = p.getUniqueId();
    if (w.op().equals("REGENERATE")) return generator.enqueue(p, w);
    if (generator.enabled) throw new IllegalStateException("INCOMPATIBLE");
    if (w.op().equals("RELIEF_BEGIN")) {
      require(
          (w.fields().size() == 3
                  || (oceanMode && (w.fields().size() == 5 || w.fields().size() == 7)))
              && w.get(2).equals(Packs.PROFILE.fingerprint())
              && a.getConfig().getBoolean("transfer.enabled", true)
              && a.ocean.all.size() < 4096);
      if (busy()
          || a.landing.busy()
          || a.claims.active != null
          || a.journey.locked(u)
          || !a.discovery.jobs.isEmpty()) throw new IllegalStateException("BUSY");
      Spec input = Spec.read(w.get(0));
      int len = Integer.parseInt(w.get(1));
      boolean saved = w.fields().size() == 7;
      int header = saved ? Integer.parseInt(w.get(6)) : len;
      require(header > 0 && header <= Relief.bound(input.size()) && len >= header);
      if (saved) {
        require(
            "SAVE4".equals(w.get(5)) && len > header && len - header <= Cargo.limit(input.size()));
        if (a.getConfig().getBoolean("transfer.trusted-only", false)) perm(p, "transfer.trusted");
      } else if (oceanMode && !a.getConfig().getBoolean("transfer.allow-legacy", true))
        throw new IllegalStateException("INCOMPATIBLE");
      var from =
          w.fields().size() >= 5
              ? new Relief.Origin(Integer.parseInt(w.get(3)), Integer.parseInt(w.get(4)))
              : null;
      approval = check(p, input);
      long now = System.currentTimeMillis();
      cooldown.values().removeIf(t -> t <= now);
      if (cooldown.containsKey(u)) throw new IllegalStateException("BUSY");
      cooldown.put(u, now + (from == null ? 15000 : 90000));
      origin = from;
      owner = u;
      token = UUID.randomUUID();
      spec = input;
      offset = 0;
      until = a.ticks + 600;
      surfaceLength = saved ? header : 0;
      deadline = a.ticks + (saved ? 18000 : 3600);
      bytes = new byte[len];
      a.session(u).token = null;
      return List.of(token.toString());
    }
    require(u.equals(owner) && !working && token.toString().equals(w.get(0)));
    if (w.op().equals("RELIEF_ABORT")) {
      reset();
      return List.of("OK");
    }
    if (w.op().equals("RELIEF_PART")) {
      require(
          w.fields().size() == 3
              && Integer.parseInt(w.get(1)) == offset
              && w.get(2).length() <= 20480);
      byte[] data = Base64.getDecoder().decode(w.get(2));
      require(data.length > 0 && data.length == Math.min(bytes.length - offset, Relief.PART));
      System.arraycopy(data, 0, bytes, offset, data.length);
      offset += data.length;
      until = a.ticks + 600;
      return List.of("" + offset);
    }
    require(w.op().equals("RELIEF_END") && offset == bytes.length);
    if (surfaceLength > 0 && a.getConfig().getBoolean("transfer.trusted-only", false))
      perm(p, "transfer.trusted");
    approval = check(p, spec);
    var project = spec;
    var packed = bytes;
    var from = origin;
    int split = surfaceLength;
    a.workers.execute(
        () -> {
          try {
            require(
                (from == null ? Relief.identity(project, packed) : from.identity(project, packed))
                    .equals(project));
            byte[] decoded =
                Relief.unpack(project.size(), split == 0 ? packed : Arrays.copyOf(packed, split));
            Cargo contents =
                split == 0
                    ? null
                    : Cargo.decode(
                        Arrays.copyOfRange(packed, split, packed.length), project.size());
            Relief relief = new Relief(project, decoded);
            a.main(
                () -> {
                  if (contents != null) {
                    direct = new LandingPlan(contents, relief, decoded);
                    bytes = null;
                  } else if (from == null) find(relief);
                  else {
                    raw = decoded;
                    surveyor = new StructureSurvey(this, relief, from);
                  }
                });
          } catch (Exception e) {
            a.main(() -> failed(e));
          }
        });
    working = true;
    return List.of("QUEUED");
  }

  void quit(UUID u) {
    generator.queue.removeIf(j -> j.user().equals(u));
    if (u.equals(owner) && !working) reset();
  }

  void reset() {
    publication = null;
    generator.clear();
    if (spawn != null) spawn.removePluginChunkTicket(a);
    owner = token = null;
    spec = null;
    bytes = raw = null;
    origin = null;
    direct = null;
    surfaceLength = 0;
    if (surveyor != null) surveyor.close();
    surveyor = null;
    structures = null;
    active = null;
    approval = null;
    working = sealing = false;
    chunk = null;
    spawn = null;
  }

  void failed(Exception e) {
    a.getLogger().warning("Surface import " + owner + " " + e);
    if (owner != null)
      a.tell(owner, "ERROR", e instanceof IllegalStateException ? err(e) : "TRANSFER_FAILED");
    reset();
  }

  List<Spec.Box> occupied() {
    List<Spec.Box> used = new ArrayList<>();
    for (var i : a.ocean.all.values()) used.add(i.box);
    for (var f : shelf.fields)
      if (!a.ocean.all.containsKey(f.survey().id()))
        used.add(new Spec.Box(f.survey().x(), f.survey().z(), f.survey().span()));
    return used;
  }

  Set<Long> loaded(World w) {
    var chunks = new HashSet<Long>();
    for (var c : w.getLoadedChunks()) chunks.add(Rings.Space.key(c.getX(), c.getZ()));
    return chunks;
  }

  Rings.Bounds bounds(World w) {
    var border = w.getWorldBorder();
    return new Rings.Bounds(
        border.getCenter().getX(), border.getCenter().getZ(), border.getSize() / 2);
  }

  void find(Relief relief) {
    try {
      var w = a.world();
      var center = a.ocean.starter();
      if (center == null) throw new IllegalStateException("NOT_CONFIGURED");
      UUID id = w.getUID(), player = owner, request = approval == null ? null : approval.id();
      long seed = w.getSeed();
      var border = bounds(w);
      var busy = occupied();
      var loaded = loaded(w);
      int gap = Math.clamp(a.getConfig().getInt("transfer.ring-clearance", 640), 640, 2048);
      int rings = Math.clamp(a.getConfig().getInt("transfer.attempts", 24), 1, 80);
      Path root = Bukkit.getWorldContainer().toPath().resolve(a.worldName);
      a.workers.execute(
          () -> {
            try {
              var site =
                  Rings.search(
                      center.box,
                      relief.n,
                      gap,
                      rings,
                      busy,
                      border,
                      new Rings.Space(root, loaded));
              var box = site.field();
              var map = relief.map(id, seed, Packs.PROFILE.fingerprint(), box.x(), box.z(), 63);
              var candidate =
                  shelf.store(
                      relief,
                      map,
                      player,
                      request,
                      structures == null ? new Blueprints() : structures,
                      generator.folder,
                      generator.folder == null ? null : generator.pace);
              Shelf.Field prepared;
              try {
                prepared =
                    generator.folder == null
                        ? null
                        : shelf.read(candidate, shelf.root.resolve(map.id() + ".coast"));
              } catch (Exception e) {
                Files.deleteIfExists(candidate);
                throw e;
              }
              if (!new Rings.Space(root, Set.of()).empty(box)) {
                Files.deleteIfExists(candidate);
                throw new IllegalStateException("NO_OCEAN");
              }
              a.main(
                  () ->
                      publication =
                          () -> {
                            try {
                              int pad = Rings.BUFFER;
                              if (a.ocean.starter() != center
                                  || a.journey.changing
                                  || !bounds(w).contains(box)
                                  || occupied().stream().anyMatch(other -> other.gap(box) < gap)
                                  || Arrays.stream(w.getLoadedChunks())
                                      .anyMatch(
                                          c -> {
                                            int x = c.getX() * 16, z = c.getZ() * 16;
                                            return x + 15 >= box.x() - pad
                                                && z + 15 >= box.z() - pad
                                                && x < box.x() + box.size() + pad
                                                && z < box.z() + box.size() + pad;
                                          })) {
                                Files.deleteIfExists(candidate);
                                throw new IllegalStateException("NO_OCEAN");
                              }
                              a.getLogger()
                                  .info(
                                      "Central island "
                                          + center.name
                                          + " · ring "
                                          + site.ring()
                                          + " · radius "
                                          + site.radius());
                              activate(shelf.commit(candidate, map.id(), prepared));
                            } catch (Exception e) {
                              failed(e);
                            }
                          });
            } catch (Exception e) {
              a.main(() -> failed(e));
            }
          });
    } catch (Exception e) {
      failed(e);
    }
  }

  static Relief terrain(Spec project) throws IOException {
    long seed = project.seed();
    int n = project.size();
    byte[] raw = new byte[2 * n * n];
    for (int z = 0; z < n; z++)
      for (int x = 0; x < n; x++) {
        int i = 2 * (z * n + x);
        int h =
            (int)
                Math.round(
                    11
                        + 11 * Relief.noise(seed, x / 57., z / 57.)
                        + 5 * Relief.noise(seed + 7, x / 25., z / 25.)
                        + 2 * Relief.noise(seed + 9, x / 9., z / 9.));
        double plateau = Relief.smooth((Math.hypot(x - n * .5, z - n * .5) - 10) / 20.);
        h = (int) Math.round(6 + (h - 6) * plateau);
        raw[i] = (byte) (32 + Math.max(2, h));
        int hash = Relief.mix(seed, x, z);
        boolean forest = plateau > .5 && Relief.noise(seed + 41, x / 29., z / 29.) > -.18;
        raw[i + 1] =
            plateau == 0
                ? 0
                : (byte)
                    ((forest ? 16 : 0)
                        + (h >= 23
                            ? Relief.STONE
                            : (hash & (forest ? 31 : 127)) == 0
                                ? ((hash & 256) == 0 ? Relief.OAK : Relief.BIRCH)
                                : Relief.GRASS));
      }
    return new Relief(project, raw);
  }

  void automatic(Player p) {
    UUID uid = p.getUniqueId();
    if (a.ocean.starter() == null) throw new IllegalStateException("NOT_CONFIGURED");
    if (busy()
        || a.landing.busy()
        || a.claims.active != null
        || a.journey.locked(uid)
        || !a.discovery.jobs.isEmpty()) throw new IllegalStateException("BUSY");
    require(a.getConfig().getBoolean("transfer.enabled", true) && a.ocean.all.size() < 4096);
    long seed = new Random().nextLong();
    var project = Spec.basic(seed, 150, "Берег " + p.getName());
    approval = check(p, project);
    owner = uid;
    working = true;
    spec = project;
    a.session(uid).token = null;
    try {
      a.workers.execute(
          () -> {
            try {
              Relief r = terrain(project);
              a.main(() -> find(r));
            } catch (Exception e) {
              a.main(() -> failed(e));
            }
          });
    } catch (Exception e) {
      reset();
      throw e;
    }
  }

  void activate(Shelf.Field f) throws Exception {
    active = f;
    spec = f.spec();
    owner = f.owner();
    working = true;
    approval = f.approval() == null ? null : a.db.requests.get(f.approval());
    var s = f.survey();
    var w = a.world();
    a.getLogger()
        .info(
            "Preparing "
                + spec.size()
                + " x "
                + spec.size()
                + " / "
                + s.area()
                + " at "
                + s.x()
                + ","
                + s.z());
    chunk =
        Claims.PAPER == null
            ? CompletableFuture.completedFuture(w.getChunkAt(s.sx() >> 4, s.sz() >> 4))
            : (CompletableFuture<?>) Claims.PAPER.invoke(w, s.sx() >> 4, s.sz() >> 4, true);
  }

  void tick() {
    try {
      if (owner == null && !recover.isEmpty() && a.claims.active == null && !a.landing.busy()) {
        activate(recover.removeFirst());
        return;
      }
      generator.tick();
      if (owner == null) return;
      if (!working) {
        if (a.ticks > until || a.ticks > deadline) {
          a.tell(owner, "ERROR", "TRANSFER_FAILED");
          reset();
        }
        return;
      }
      if (generator.running != null && generator.pace.permits() == 0 && active == null) return;
      if (publication != null) {
        var ready = publication;
        publication = null;
        ready.run();
        return;
      }
      if (direct != null) {
        var next = direct;
        if (!next.validate()) return;
        direct = null;
        if (generator.running != null) generator.percent = 98;
        a.workers.execute(
            () -> {
              try {
                var output = next.compile();
                a.main(
                    () -> {
                      structures = next.plan;
                      if (generator.running != null) generator.percent = 99;
                      a.getLogger()
                          .info(
                              (generator.running == null ? "SAVE4" : "REGEN5")
                                  + " · structures="
                                  + next.cargo.buildings.size()
                                  + " omitted="
                                  + next.cargo.omitted
                                  + " featureRecords="
                                  + next.features.size()
                                  + " chunks="
                                  + structures.count
                                  + " bytes="
                                  + structures.bytes);
                      find(output);
                    });
              } catch (Exception e) {
                a.main(() -> failed(e));
              }
            });
        return;
      }
      if (surveyor != null) {
        var job = surveyor;
        if (!job.tick()) return;
        job.close();
        surveyor = null;
        structures = job.plan;
        a.getLogger()
            .info(
                "Structures prepared "
                    + job.generated
                    + " · fragments="
                    + structures.count
                    + " · bytes="
                    + structures.bytes);
        a.workers.execute(
            () -> {
              try {
                var finalRelief =
                    job.reserved.isEmpty()
                        ? job.relief
                        : new Relief(job.relief.spec, raw, job.reserved);
                a.main(() -> find(finalRelief));
              } catch (Exception e) {
                a.main(() -> failed(e));
              }
            });
        return;
      }
      if (sealing) {
        if (a.claims.active == null) reset();
        return;
      }
      if (chunk == null || !chunk.isDone()) return;
      spawn = (Chunk) chunk.join();
      spawn.addPluginChunkTicket(a);
      var s = active.survey();
      var i = new Ocean.Island(Ocean.SYSTEM, s, "RESERVED");
      i.name = spec.name();
      a.safe(i);
      require(
          active.volume() != null
              || a.world().getBlockAt(s.sx(), s.sy() - 1, s.sz()).getType()
                  == Shelf.top(
                      active.kind((s.sz() - s.z()) * s.span() + s.sx() - s.x()),
                      s.sy() - 64,
                      Relief.mix(spec.seed(), s.sx() - s.x(), s.sz() - s.z())));
      require(a.claims.active == null && !a.ocean.all.containsKey(i.id));
      a.ocean.register(i);
      var job = a.claims.new Job();
      job.i = i;
      job.uid = owner;
      job.id = UUID.randomUUID();
      job.approval = approval;
      job.random = true;
      a.claims.active = job;
      sealing = true;
    } catch (Exception | LinkageError e) {
      failed(e instanceof Exception ex ? ex : new IOException(e));
    }
  }
}
