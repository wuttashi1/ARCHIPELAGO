package arch.probe;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.damage.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class Probe extends JavaPlugin implements Listener {
  long prev;
  List<Long> timings = new ArrayList<>();

  public void onEnable() {
    if (!"127.0.0.1".equals(getServer().getIp()) || !Boolean.getBoolean("arch.smoke"))
      throw new IllegalStateException("loopback tests only");
    Bukkit.getPluginManager().registerEvents(this, this);
    Bukkit.getScheduler()
        .runTaskTimer(
            this,
            () -> {
              long now = System.nanoTime();
              if (prev != 0) timings.add(now - prev);
              prev = now;
            },
            50,
            1);
  }

  void check(String name, Event event, boolean deny) {
    Bukkit.getPluginManager().callEvent(event);
    boolean pass = ((Cancellable) event).isCancelled() == deny;
    getLogger().info("CHECK " + name + " " + (pass ? "PASS" : "FAIL"));
  }

  @EventHandler
  public void join(PlayerJoinEvent e) {
    var p = e.getPlayer();
    if (p.getName().startsWith("Player")) {
      p.addAttachment(this, "archipelago.admin.starter", true);
      p.addAttachment(this, "archipelago.bypass.size", true);
    }
    if (p.hasPlayedBefore()) return;
    Bukkit.getScheduler()
        .runTaskLater(
            this,
            () -> {
              var w = p.getWorld();
              var center = p.getLocation().getBlock().getRelative(BlockFace.DOWN);
              var edge = center;
              for (int k = 0; k < 256; k++) {
                var next = edge.getRelative(BlockFace.EAST);
                var probe = new BlockBreakEvent(next, p);
                Bukkit.getPluginManager().callEvent(probe);
                if (!probe.isCancelled()) break;
                edge = next;
              }
              var outside = edge.getRelative(BlockFace.EAST);
              check("visitor", new BlockBreakEvent(center, p), true);
              check(
                  "air", new BlockBreakEvent(w.getBlockAt(edge.getX(), 290, edge.getZ()), p), true);
              check(
                  "seabed",
                  new BlockBreakEvent(w.getBlockAt(center.getX(), -63, center.getZ()), p),
                  true);
              check("ocean", new BlockBreakEvent(outside, p), false);
              check(
                  "piston",
                  new BlockPistonExtendEvent(outside, List.of(edge), BlockFace.WEST),
                  true);
              check("flow", new BlockFromToEvent(outside, edge), true);
              check("fire", new BlockBurnEvent(center), true);
              check(
                  "bucket",
                  new PlayerBucketEmptyEvent(
                      p,
                      edge,
                      outside,
                      BlockFace.WEST,
                      Material.WATER_BUCKET,
                      new ItemStack(Material.WATER_BUCKET),
                      EquipmentSlot.HAND),
                  true);
              check(
                  "place",
                  new BlockPlaceEvent(
                      center,
                      center.getState(),
                      center,
                      new ItemStack(Material.STONE),
                      p,
                      true,
                      EquipmentSlot.HAND),
                  true);
              check(
                  "retract",
                  new BlockPistonRetractEvent(outside, List.of(edge), BlockFace.EAST),
                  true);
              check(
                  "ignition",
                  new BlockIgniteEvent(
                      center, BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL, p, null),
                  true);
              check(
                  "dispense",
                  new BlockDispenseEvent(
                      outside, new ItemStack(Material.WATER_BUCKET), new org.bukkit.util.Vector()),
                  true);
              var damage =
                  DamageSource.builder(DamageType.PLAYER_ATTACK)
                      .withCausingEntity(p)
                      .withDirectEntity(p)
                      .build();
              check(
                  "pvp",
                  new EntityDamageByEntityEvent(
                      p, p, EntityDamageEvent.DamageCause.ENTITY_ATTACK, damage, 1),
                  true);
              var targets = new ArrayList<>(List.of(edge, outside));
              Bukkit.getPluginManager()
                  .callEvent(
                      new EntityExplodeEvent(
                          p, outside.getLocation(), targets, 1, ExplosionResult.DESTROY));
              getLogger()
                  .info("CHECK explosion " + (targets.equals(List.of(outside)) ? "PASS" : "FAIL"));
              var cow = w.createEntity(center.getLocation(), Cow.class);
              check(
                  "animal",
                  new EntityDamageByEntityEvent(
                      p, cow, EntityDamageEvent.DamageCause.ENTITY_ATTACK, damage, 1),
                  true);
              check("interact", new PlayerInteractEntityEvent(p, cow, EquipmentSlot.HAND), true);
              var enemy = w.createEntity(center.getLocation(), Zombie.class);
              check(
                  "enemy",
                  new EntityDamageByEntityEvent(
                      p, enemy, EntityDamageEvent.DamageCause.ENTITY_ATTACK, damage, 1),
                  false);
              check(
                  "mobGrief",
                  new EntityChangeBlockEvent(enemy, center, Material.AIR.createBlockData()),
                  true);
              var cart =
                  w.createEntity(
                      center.getLocation(), org.bukkit.entity.minecart.StorageMinecart.class);
              try {
                var ctor =
                    VehicleDamageEvent.class.getConstructor(
                        Vehicle.class, DamageSource.class, Entity.class, double.class);
                check("cart", ctor.newInstance(cart, damage, p, 1d), true);
              } catch (NoSuchMethodException spigot) {
                check("cart", new VehicleDamageEvent(cart, p, 1), true);
              } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
              }
              check("enter", new VehicleEnterEvent(cart, p), true);
              var outer =
                  w.createEntity(
                      outside.getLocation(), org.bukkit.entity.minecart.StorageMinecart.class);
              check(
                  "hopper",
                  new InventoryMoveItemEvent(
                      outer.getInventory(),
                      new ItemStack(Material.STONE),
                      cart.getInventory(),
                      true),
                  true);
              var perm = p.addAttachment(this, "archipelago.bypass.protection", true);
              check("bypass", new BlockBreakEvent(center, p), false);
              p.removeAttachment(perm);
              check("revoked", new BlockBreakEvent(center, p), true);
            },
            40);
  }

  @EventHandler
  public void exercise(PlayerJoinEvent event) {
    var p = event.getPlayer();
    String island = System.getProperty("arch.integration");
    if (island == null || !p.getName().equals("ArchTest")) return;
    var scheduler = Bukkit.getScheduler();
    var console = Bukkit.getConsoleSender();
    if (p.hasPlayedBefore()) {
      scheduler.runTaskLater(
          this,
          () -> {
            if (Boolean.getBoolean("arch.testFrames")) frames(p);
            getLogger()
                .info(
                    "REJOIN "
                        + p.getLocation()
                        + " boats "
                        + p.getInventory().all(Material.OAK_BOAT).size());
            Bukkit.dispatchCommand(console, "arch travel status ArchTest");
            p.performCommand("island travel confirm");
          },
          50);
      return;
    }
    scheduler.runTaskLater(
        this,
        () -> Bukkit.dispatchCommand(console, "arch admin create ArchTest " + island + " override"),
        70);
    scheduler.runTaskLater(
        this,
        () -> {
          getLogger().info("BOATS " + p.getInventory().all(Material.OAK_BOAT).size());
          p.performCommand("island travel");
          p.performCommand("island firsttp confirm");
        },
        100);
    scheduler.runTaskLater(
        this,
        () -> {
          Bukkit.getPluginManager()
              .callEvent(new PlayerMoveEvent(p, p.getLocation(), p.getLocation().add(.25, 0, 0)));
          Bukkit.dispatchCommand(console, "arch travel status ArchTest");
          p.performCommand("island firsttp");
          p.performCommand("island travel confirm");
        },
        125);
    scheduler.runTaskLater(
        this,
        () -> {
          p.damage(1);
          Bukkit.dispatchCommand(console, "arch travel status ArchTest");
        },
        145);
    scheduler.runTaskLater(
        this,
        () -> {
          Bukkit.dispatchCommand(console, "arch travel revoke ArchTest confirm");
          Bukkit.dispatchCommand(console, "arch travel status ArchTest");
          Bukkit.dispatchCommand(console, "arch travel grant ArchTest confirm");
          Bukkit.dispatchCommand(console, "arch travel status ArchTest");
          p.addAttachment(this, "archipelago.admin.teleport", true);
          p.performCommand("arch admin island teleport " + island);
        },
        175);
    scheduler.runTaskLater(
        this,
        () -> {
          Bukkit.dispatchCommand(console, "arch travel status ArchTest");
          Bukkit.getPluginManager()
              .callEvent(new PlayerMoveEvent(p, p.getLocation().add(-.1, 0, 0), p.getLocation()));
          Bukkit.dispatchCommand(console, "arch travel status ArchTest");
          var nether =
              Bukkit.getWorlds().stream()
                  .filter(w -> w.getEnvironment() == World.Environment.NETHER)
                  .findFirst()
                  .orElseThrow();
          check(
              "unsafe Nether",
              new PlayerTeleportEvent(
                  p,
                  p.getLocation(),
                  new Location(nether, 0, -40, 0),
                  PlayerTeleportEvent.TeleportCause.NETHER_PORTAL),
              true);
        },
        195);
  }

  // Optional fixture for a disposable copy of the seed 42 integration save only.
  void frames(Player p) {
    World main = Bukkit.getWorlds().getFirst(),
        nether =
            Bukkit.getWorlds().stream()
                .filter(w -> w.getEnvironment() == World.Environment.NETHER)
                .findFirst()
                .orElseThrow();
    for (int x = 752; x <= 753; x++) {
      Location n = flat(nether, 94, -19), w = flat(main, x, -152);
      if (n == null || w == null) continue;
      getLogger().info("FRAMES " + w + " / " + n);
      for (Location target : List.of(n, w)) {
        var base = target.getBlock();
        for (int dx = -1; dx <= 2; dx++)
          for (int dy = -1; dy <= 3; dy++)
            base.getRelative(dx, dy, 0)
                .setType(
                    dx == -1 || dx == 2 || dy == -1 || dy == 3
                        ? Material.OBSIDIAN
                        : Material.NETHER_PORTAL,
                    false);
      }
      p.setGameMode(GameMode.CREATIVE);
      p.teleport(w);
      p.setPortalCooldown(0);
      Bukkit.getScheduler()
          .runTaskLater(
              this,
              () -> {
                getLogger().info("PORTAL OUT " + p.getLocation());
                if (p.getWorld() != nether) return;
                p.teleport(n.clone().add(0, 0, 1));
                Bukkit.getScheduler()
                    .runTaskLater(
                        this,
                        () -> {
                          p.teleport(n);
                          p.setPortalCooldown(0);
                        },
                        20);
              },
              90);
      Bukkit.getScheduler()
          .runTaskLater(this, () -> getLogger().info("PORTAL BACK " + p.getLocation()), 200);
      return;
    }
    getLogger().warning("No natural pair");
  }

  Location flat(World w, int x, int z) {
    int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
    if (y < 0 || y > w.getMaxHeight() - 7) return null;
    for (int u = -1; u <= 2; u++)
      for (int k = 0; k <= 1; k++) {
        var b = w.getBlockAt(x + u, y, z + k);
        if (!b.getType().isOccluding()
            || b.getType() == Material.MAGMA_BLOCK
            || b.getType().name().contains("LEAVES")) return null;
        for (int j = 1; j <= 4; j++) if (!b.getRelative(0, j, 0).getType().isAir()) return null;
      }
    return new Location(w, x + .5, y + 1, z + .5);
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void portal(PlayerPortalEvent e) {
    getLogger().info("Portal attempt " + e.getTo() + " cancelled=" + e.isCancelled());
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void portalExit(PlayerTeleportEvent e) {
    if (e.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL)
      getLogger().info("Portal exit " + e.getTo() + " cancelled=" + e.isCancelled());
  }

  public void onDisable() {
    if (timings.isEmpty()) return;
    timings.sort(null);
    long n = timings.size();
    double ms = timings.stream().mapToLong(Long::longValue).average().orElse(0) / 1e6;
    getLogger()
        .info(
            "TIMING samples="
                + n
                + " TPS="
                + 1000 / ms
                + " p95interval="
                + timings.get((int) (n * .95)) / 1e6
                + " max="
                + timings.getLast() / 1e6);
  }
}
