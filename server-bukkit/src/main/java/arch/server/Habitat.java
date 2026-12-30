package arch.server;

import arch.Relief;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.world.*;
import org.bukkit.persistence.PersistentDataType;

/** Upgrade biome cells on the main thread, without rewriting terrain or replacing any entities. */
final class Habitat implements Listener {
  final Archipelago app;
  final Shelf shelf;
  final NamespacedKey updated;
  final Map<Long, Chunk> pending = new LinkedHashMap<>();
  final ArrayDeque<Long> saved = new ArrayDeque<>();
  final Set<Long> held = new HashSet<>();
  boolean scanning;
  int running, checked, changed, animals, errors, skipped;

  Habitat(Archipelago app, Shelf shelf) {
    this.app = app;
    this.shelf = shelf;
    updated = new NamespacedKey(app, "habitat_5");
  }

  void start() {
    if (shelf.sea != null) for (var c : app.world().getLoadedChunks()) queue(c);
  }

  void queue(Chunk c) {
    if (c.getWorld().getUID().equals(shelf.sea))
      pending.put(Rings.Space.key(c.getX(), c.getZ()), c);
  }

  @EventHandler
  public void load(ChunkLoadEvent e) {
    queue(e.getChunk());
  }

  @EventHandler
  public void unload(ChunkUnloadEvent e) {
    var c = e.getChunk();
    if (c.getWorld().getUID().equals(shelf.sea))
      if (!held.contains(Rings.Space.key(c.getX(), c.getZ())))
        pending.remove(Rings.Space.key(c.getX(), c.getZ()));
  }

  @EventHandler(ignoreCancelled = true)
  public void natural(CreatureSpawnEvent e) {
    if (e.getEntityType() != EntityType.POLAR_BEAR
        || !e.getLocation().getWorld().getUID().equals(shelf.sea)) return;
    if (!Set.of("CHUNK_GEN", "NATURAL", "DEFAULT").contains(e.getSpawnReason().name())) return;
    int x = e.getLocation().getBlockX() & ~3, z = e.getLocation().getBlockZ() & ~3;
    var bio = shelf.surface(shelf.field(x, z), x, z);
    if (bio != Biome.SNOWY_PLAINS && bio != Biome.ICE_SPIKES && bio != Biome.SNOWY_BEACH)
      e.setCancelled(true);
  }

  String status() {
    return "Habitat · checked="
        + checked
        + " changed="
        + changed
        + " animals="
        + animals
        + " queued="
        + (saved.size() + pending.size() + running)
        + " scan="
        + scanning
        + " skipped="
        + skipped
        + " errors="
        + errors
        + " water="
        + app.buffer;
  }

  // Paper's generate=false requests exclude ungenerated parts of the ocean.
  void scan() {
    Archipelago.require(
        !scanning && saved.isEmpty() && running == 0 && shelf.sea != null && Claims.PAPER != null);
    var root = Bukkit.getWorldContainer().toPath().resolve(app.worldName);
    scanning = true;
    try {
      app.workers.execute(
          () -> {
            var list = new ArrayList<Long>();
            try {
              for (Path base : List.of(root, root.resolve("dimensions/minecraft/overworld"))) {
                var dir = base.resolve("region");
                if (!Files.isDirectory(dir)) continue;
                try (var paths = Files.newDirectoryStream(dir, "r.*.*.mca")) {
                  for (Path path : paths) {
                    String[] parts = path.getFileName().toString().split("\\.");
                    int rx = Integer.parseInt(parts[1]), rz = Integer.parseInt(parts[2]);
                    try (var in =
                        new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
                      for (int i = 0; i < 1024; i++)
                        if (in.readInt() != 0) {
                          if (list.size() >= 200000) throw new IOException("Region scan limit");
                          list.add(Rings.Space.key(rx * 32 + (i & 31), rz * 32 + (i >> 5)));
                        }
                    }
                  }
                }
              }
              app.main(
                  () -> {
                    saved.addAll(list);
                    scanning = false;
                    app.getLogger().info("Habitat scan queued " + list.size());
                  });
            } catch (Exception e) {
              app.main(
                  () -> {
                    scanning = false;
                    failure(e);
                  });
            }
          });
    } catch (RuntimeException e) {
      scanning = false;
      throw e;
    }
  }

  void failure(Throwable t) {
    if (++errors < 6) app.getLogger().warning("Habitat: " + t);
  }

  private void accept(long id, Object result, Throwable error) {
    running--;
    if (!app.isEnabled()) return;
    if (error != null) {
      failure(error);
    } else if (result instanceof Chunk chunk) {
      if (chunk.getPersistentDataContainer().has(updated, PersistentDataType.BYTE)) return;
      try {
        // Only release tickets we acquired. An active landing may already own the ticket.
        if (chunk.addPluginChunkTicket(app)) held.add(id);
        queue(chunk);
      } catch (Exception | LinkageError e) {
        failure(e);
      }
    } else skipped++;
  }

  void tick() {
    if (shelf.sea == null) return;
    if (pending.size() < 24 && !saved.isEmpty() && running < 10) {
      for (int i = 0; i < 4 && !saved.isEmpty() && running < 10; i++) {
        long id = saved.removeFirst();
        running++;
        try {
          var future =
              (CompletableFuture<?>)
                  Claims.PAPER.invoke(app.world(), (int) (id >> 32), (int) id, false);
          future.whenComplete(
              (c, e) -> {
                Runnable ready = () -> accept(id, c, e);
                // Paper releases its async load ticket after the callback, before the next tick.
                if (Bukkit.isPrimaryThread()) ready.run();
                else app.main(ready);
              });
        } catch (Exception e) {
          running--;
          failure(e);
        }
      }
    }
    long begin = System.nanoTime();
    for (int count = 0;
        count < 6 && !pending.isEmpty() && System.nanoTime() - begin < 2_000_000;
        count++) {
      long id = pending.keySet().iterator().next();
      Chunk c = pending.remove(id);
      try {
        if (c.isLoaded()) upgrade(c);
        else if (held.contains(id)) failure(new IllegalStateException("Ticket lost " + id));
      } catch (Exception | LinkageError e) {
        failure(e);
      } finally {
        if (held.remove(id)) c.removePluginChunkTicket(app);
      }
    }
  }

  // Paper and Spigot use different GameRule declarations (class vs interface).
  private final GameRule<?> spawnRule = spawnRule();

  static GameRule<?> spawnRule() {
    for (String name : List.of("SPAWN_MOBS", "DO_MOB_SPAWNING")) {
      try {
        return (GameRule<?>) GameRule.class.getField(name).get(null);
      } catch (ReflectiveOperationException ignored) {
      }
    }
    return null;
  }

  private boolean spawning(World w) {
    return spawnRule != null && Boolean.TRUE.equals(w.getGameRuleValue(spawnRule));
  }

  void upgrade(Chunk c) {
    var meta = c.getPersistentDataContainer();
    if (meta.has(updated, PersistentDataType.BYTE)) return;
    World w = c.getWorld();
    int ox = c.getX() << 4, oz = c.getZ() << 4;
    boolean dirty = false, land = false;
    for (int x = ox; x < ox + 16; x += 4)
      for (int z = oz; z < oz + 16; z += 4) {
        var f = shelf.field(x, z);
        if (f != null && f.volume() != null) {
          land = true;
          continue;
        }
        var biome = shelf.surface(f, x, z);
        boolean water = biome == Biome.OCEAN;
        if (!water) land = true;
        for (int y = water ? w.getMinHeight() : 32; y < w.getMaxHeight(); y += 4) {
          if (w.getBiome(x, y, z) != biome) {
            w.setBiome(x, y, z, biome);
            dirty = true;
          }
        }
      }
    checked++;
    if (dirty) changed++;
    meta.set(updated, PersistentDataType.BYTE, (byte) 1);
    // One deterministic herd opportunity per 16 chunks. Do not replenish on reload.
    if (!land || !w.getAllowAnimals() || !spawning(w)) return;
    int hash = Relief.mix(w.getSeed(), c.getX(), c.getZ());
    if ((hash & 15) != 0) return;
    for (Entity e : c.getEntities()) if (e instanceof Animals && !(e instanceof PolarBear)) return;
    int made = 0;
    EntityType species = null;
    for (int j = 0; j < 20 && made < 2; j++) {
      int point = Relief.mix(hash, j, 31);
      int x = ox + 2 + Math.floorMod(point, 12), z = oz + 2 + Math.floorMod(point >> 12, 12);
      var f = shelf.field(x, z);
      if (f == null) continue;
      var s = f.survey();
      int h = 63 + f.level((z - s.z()) * s.span() + x - s.x());
      if (h < 65 || Math.abs(x - s.sx()) + Math.abs(z - s.sz()) < 12) continue;
      var b = w.getBlockAt(x, h, z);
      if (b.getType() != Material.GRASS_BLOCK
          || !b.getRelative(0, 1, 0).getType().isAir()
          || !b.getRelative(0, 2, 0).getType().isAir()
          || b.getRelative(0, 1, 0).getLightFromSky() < 9) continue;
      var spot = new Location(w, x + .5, h + 1, z + .5);
      if (!w.getNearbyEntities(spot, 1, 1.8, 1).isEmpty()) continue;
      var type = species(b.getBiome().getKey().getKey(), hash >>> 4);
      if (type == null || species != null && species != type) continue;
      species = type;
      if (w.spawnEntity(spot, type).isValid()) {
        animals++;
        made++;
      }
    }
  }

  static EntityType species(String biome, int seed) {
    if (biome.equals("mushroom_fields")) return EntityType.MOOSHROOM;
    if (biome.contains("snow") || biome.equals("grove")) return EntityType.RABBIT;
    if (biome.contains("ocean")
        || biome.contains("river")
        || biome.contains("beach")
        || biome.contains("peak")
        || biome.contains("shore")
        || biome.contains("badlands")
        || Set.of("desert", "pale_garden", "ice_spikes").contains(biome)) return null;
    if (biome.contains("jungle")) return EntityType.CHICKEN;
    if (biome.contains("meadow")) return EntityType.SHEEP;
    return switch (seed & 3) {
      case 0 -> EntityType.SHEEP;
      case 1 -> EntityType.PIG;
      case 2 -> EntityType.CHICKEN;
      default -> EntityType.COW;
    };
  }
}
