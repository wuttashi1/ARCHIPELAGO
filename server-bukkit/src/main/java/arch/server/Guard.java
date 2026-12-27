package arch.server;

import static arch.server.Ocean.*;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.*;
import org.bukkit.event.world.*;

final class Guard implements Listener {
  final Archipelago app;
  final Map<UUID, Long> notices = new HashMap<>();
  final Map<UUID, Long> bypassLog = new HashMap<>();
  final Map<UUID, Island> last = new HashMap<>();

  Guard(Archipelago app) {
    this.app = app;
  }

  Island at(Location l) {
    return app.ocean.find(l, false, app.buffer);
  }

  @EventHandler
  public void hostile(CreatureSpawnEvent e) {
    Island i = at(e.getLocation());
    if (i != null
        && i.starter()
        && e.getEntity() instanceof Enemy
        && !app.journey.lobby("hostile-mob-spawning")) e.setCancelled(true);
  }

  boolean deny(Entity actor, Location loc, String action) {
    if ((app.imports.locked(loc) || app.landing.inside(loc)) && !action.equals("visit"))
      return true;
    Island i = at(loc);
    if (i == null) return false;
    if (i.starter() && (action.equals("visit") || app.journey.lobby(action))) return false;
    if (i.state.equals("STARTER")
        && actor instanceof Player p
        && app.commons.allowed(p, loc, action)) return false;
    if (actor instanceof Player p) {
      UUID uid = p.getUniqueId();
      if (i.can(uid, action) && (!i.owner.equals(SYSTEM) || action.equals("visit"))) return false;
      long now = System.currentTimeMillis();
      boolean skip = i.published() && p.hasPermission("archipelago.bypass.protection");
      var log = skip ? bypassLog : notices;
      if (now - log.getOrDefault(uid, 0L) > 2000) {
        log.put(uid, now);
        if (skip) app.db.log("BYPASS " + uid + " " + action + " " + i.id);
        else if (i.state.equals("STARTER")
            && Set.of("place", "break", "switches").contains(action)
            && !app.commons.builder(p))
          p.sendMessage(
              "§3Гавань §7· Строительство после "
                  + app.commons.hours()
                  + " ч активной игры. Сейчас "
                  + (app.db.player(uid).seconds / 60)
                  + " мин. §f/island menu");
        else p.sendMessage("§3ARCH §7/ " + i.name + " · " + app.message(p, "NOT_ALLOWED"));
      }
      return !skip;
    }
    return true;
  }

  boolean crosses(Location a, Location b) {
    return at(a) != at(b);
  }

  void block(Cancellable e, Entity p, Block b, String op) {
    if (b == null) return;
    var l = b.getLocation();
    var i = at(l);
    if (deny(p, l, op)
        || i != null
            && !i.survey.contains(l.getBlockX(), l.getBlockZ())
            && deny(p, l, "waterBuild")) e.setCancelled(true);
  }

  @EventHandler
  public void bucketMob(PlayerBucketEntityEvent e) {
    if (deny(e.getPlayer(), e.getEntity().getLocation(), "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void harvest(PlayerHarvestBlockEvent e) {
    block(e, e.getPlayer(), e.getHarvestedBlock(), "break");
  }

  @EventHandler
  public void take(PlayerTakeLecternBookEvent e) {
    block(e, e.getPlayer(), e.getLectern().getBlock(), "containers");
  }

  @EventHandler
  public void sign(PlayerSignOpenEvent e) {
    block(e, e.getPlayer(), e.getSign().getBlock(), "place");
  }

  @EventHandler
  public void edit(SignChangeEvent e) {
    block(e, e.getPlayer(), e.getBlock(), "place");
  }

  @EventHandler
  public void prime(TNTPrimeEvent e) {
    if (disabled(e.getBlock().getLocation(), "explosions")) e.setCancelled(true);
  }

  @EventHandler
  public void unleash(PlayerUnleashEntityEvent e) {
    if (deny(e.getPlayer(), e.getEntity().getLocation(), "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void shoot(ProjectileHitEvent e) {
    var b = e.getHitBlock();
    if (b != null
        && at(b.getLocation()) != null
        && deny(
            e.getEntity().getShooter() instanceof Player p ? p : null,
            b.getLocation(),
            "switches")) {
      e.setCancelled(true);
      e.getEntity().remove();
    }
  }

  @EventHandler
  public void collision(EntityInteractEvent e) {
    if (at(e.getBlock().getLocation()) != null) e.setCancelled(true);
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void mined(BlockBreakEvent e) {
    app.activity(e.getPlayer(), e.getBlock().getLocation());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void built(BlockPlaceEvent e) {
    app.activity(e.getPlayer(), e.getBlock().getLocation());
  }

  @EventHandler
  public void breakBlock(BlockBreakEvent e) {
    block(e, e.getPlayer(), e.getBlock(), "break");
  }

  @EventHandler
  public void place(BlockPlaceEvent e) {
    block(e, e.getPlayer(), e.getBlock(), "place");
    if (e instanceof BlockMultiPlaceEvent multi)
      for (var b : multi.getReplacedBlockStates()) block(e, e.getPlayer(), b.getBlock(), "place");
  }

  @EventHandler
  public void bucket(PlayerBucketEmptyEvent e) {
    block(e, e.getPlayer(), e.getBlock(), "place");
  }

  @EventHandler
  public void fill(PlayerBucketFillEvent e) {
    block(e, e.getPlayer(), e.getBlock(), "break");
  }

  @EventHandler
  public void interact(PlayerInteractEvent e) {
    Block b = e.getClickedBlock();
    if (b == null || e.getAction() == Action.LEFT_CLICK_BLOCK) return;
    if (e.getAction() == Action.RIGHT_CLICK_BLOCK
        && app.commons.zone(b.getLocation())
        && b.getType() == Material.SWEET_BERRY_BUSH
        && app.commons.harvest(b)) {
      e.setUseItemInHand(Event.Result.DENY);
      return;
    }
    String op =
        e.getAction() == Action.PHYSICAL
            ? "break"
            : b.getState() instanceof Container ? "containers" : "switches";
    boolean boat =
        e.hasItem()
            && (e.getMaterial().name().endsWith("_BOAT")
                || e.getMaterial().name().endsWith("_RAFT"));
    if (boat
        && at(b.getLocation()) != null
        && at(b.getLocation()).starter()
        && app.journey.lobby("transport")) return;
    if (deny(e.getPlayer(), b.getLocation(), op)
        && !(e.getAction() == Action.RIGHT_CLICK_BLOCK
            && !b.getType().isInteractable()
            && e.hasItem()
            && e.getMaterial().isEdible())) e.setCancelled(true);
    if (e.hasItem()
        && !(op.equals("containers") && !e.getPlayer().isSneaking())
        && e.getAction() == Action.RIGHT_CLICK_BLOCK
        && deny(e.getPlayer(), b.getRelative(e.getBlockFace()).getLocation(), "place"))
      e.setUseItemInHand(Event.Result.DENY);
  }

  @EventHandler
  public void open(InventoryOpenEvent e) {
    if (e.getInventory() instanceof org.bukkit.inventory.DoubleChestInventory d
        && (deny(e.getPlayer(), d.getLeftSide().getLocation(), "containers")
            || deny(e.getPlayer(), d.getRightSide().getLocation(), "containers")))
      e.setCancelled(true);
    else if (deny(e.getPlayer(), e.getInventory().getLocation(), "containers"))
      e.setCancelled(true);
  }

  @EventHandler
  public void click(InventoryClickEvent e) {
    if (deny(e.getWhoClicked(), e.getView().getTopInventory().getLocation(), "containers"))
      e.setCancelled(true);
  }

  @EventHandler
  public void drag(InventoryDragEvent e) {
    if (deny(e.getWhoClicked(), e.getView().getTopInventory().getLocation(), "containers"))
      e.setCancelled(true);
  }

  @EventHandler
  public void move(InventoryMoveItemEvent e) {
    if (app.commons.zone(e.getSource().getLocation())
            != app.commons.zone(e.getDestination().getLocation())
        || crosses(e.getSource().getLocation(), e.getDestination().getLocation()))
      e.setCancelled(true);
  }

  @EventHandler
  public void pickup(InventoryPickupItemEvent e) {
    if (crosses(e.getInventory().getLocation(), e.getItem().getLocation())) e.setCancelled(true);
  }

  @EventHandler
  public void liquid(BlockFromToEvent e) {
    if (crosses(e.getBlock().getLocation(), e.getToBlock().getLocation())) e.setCancelled(true);
  }

  @EventHandler
  public void sponge(SpongeAbsorbEvent e) {
    e.getBlocks().removeIf(b -> crosses(e.getBlock().getLocation(), b.getLocation()));
  }

  @EventHandler
  public void redstone(BlockRedstoneEvent e) {
    Block b = e.getBlock();
    Location origin = b.getLocation();
    if (at(origin) == null || e.getNewCurrent() <= e.getOldCurrent()) return;
    for (var face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
      if (crosses(origin, b.getRelative(face).getLocation())) {
        e.setNewCurrent(e.getOldCurrent());
        break;
      }
    }
  }

  @EventHandler
  public void dispense(BlockDispenseEvent e) {
    Location l = e.getBlock().getLocation();
    for (BlockFace f : BlockFace.values())
      if (crosses(l, e.getBlock().getRelative(f).getLocation())) e.setCancelled(true);
  }

  void piston(BlockPistonEvent e, List<Block> blocks) {
    Location l = e.getBlock().getLocation();
    if (crosses(l, e.getBlock().getRelative(e.getDirection()).getLocation())) e.setCancelled(true);
    for (Block b : blocks)
      if (crosses(l, b.getLocation())
          || crosses(l, b.getRelative(e.getDirection()).getLocation())
          || crosses(l, b.getRelative(e.getDirection().getOppositeFace()).getLocation()))
        e.setCancelled(true);
  }

  @EventHandler
  public void extend(BlockPistonExtendEvent e) {
    piston(e, e.getBlocks());
  }

  @EventHandler
  public void retract(BlockPistonRetractEvent e) {
    piston(e, e.getBlocks());
  }

  boolean disabled(Location l, String flag) {
    Island i = at(l);
    return i != null
        && (i.starter() ? !app.journey.lobby(flag) : !i.published() || !i.options.contains(flag));
  }

  void blast(Location from, List<Block> blocks) {
    blocks.removeIf(b -> crosses(from, b.getLocation()) || disabled(b.getLocation(), "explosions"));
  }

  @EventHandler
  public void explode(EntityExplodeEvent e) {
    blast(e.getLocation(), e.blockList());
  }

  @EventHandler
  public void blast(BlockExplodeEvent e) {
    blast(e.getBlock().getLocation(), e.blockList());
  }

  @EventHandler
  public void burn(BlockBurnEvent e) {
    if (disabled(e.getBlock().getLocation(), "fireSpread")) e.setCancelled(true);
  }

  @EventHandler
  public void ignite(BlockIgniteEvent e) {
    if (disabled(e.getBlock().getLocation(), "fireSpread")
        || deny(e.getPlayer(), e.getBlock().getLocation(), "place")) e.setCancelled(true);
  }

  @EventHandler
  public void spread(BlockSpreadEvent e) {
    if (crosses(e.getSource().getLocation(), e.getBlock().getLocation())
        || e.getSource().getType() == Material.FIRE
            && disabled(e.getBlock().getLocation(), "fireSpread")) e.setCancelled(true);
  }

  @EventHandler
  public void grow(StructureGrowEvent e) {
    e.getBlocks().removeIf(b -> crosses(e.getLocation(), b.getLocation()));
  }

  @EventHandler
  public void fertilize(BlockFertilizeEvent e) {
    e.getBlocks().removeIf(b -> crosses(e.getBlock().getLocation(), b.getLocation()));
  }

  @EventHandler
  public void form(EntityBlockFormEvent e) {
    block(e, e.getEntity(), e.getBlock(), "place");
  }

  @EventHandler
  public void change(EntityChangeBlockEvent e) {
    if (e.getEntity() instanceof Player p) block(e, p, e.getBlock(), "break");
    else if (disabled(e.getBlock().getLocation(), "mobGriefing")
        || crosses(e.getEntity().getLocation(), e.getBlock().getLocation())) e.setCancelled(true);
  }

  @EventHandler
  public void entity(EntityPlaceEvent e) {
    block(e, e.getPlayer(), e.getBlock(), e.getEntity() instanceof Boat ? "transport" : "entities");
  }

  @EventHandler
  public void hang(HangingPlaceEvent e) {
    block(e, e.getPlayer(), e.getBlock(), e.getEntity() instanceof Boat ? "transport" : "entities");
  }

  @EventHandler
  public void unhang(HangingBreakEvent e) {
    if (deny(
        e instanceof HangingBreakByEntityEvent b ? b.getRemover() : null,
        e.getEntity().getLocation(),
        "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void manipulate(PlayerArmorStandManipulateEvent e) {
    use(e);
  }

  @EventHandler
  public void precise(PlayerInteractAtEntityEvent e) {
    use(e);
  }

  @EventHandler
  public void use(PlayerInteractEntityEvent e) {
    Entity target = e.getRightClicked();
    if (deny(
        e.getPlayer(), target.getLocation(), target instanceof Boat ? "transport" : "entities"))
      e.setCancelled(true);
  }

  @EventHandler
  public void shear(PlayerShearEntityEvent e) {
    if (deny(e.getPlayer(), e.getEntity().getLocation(), "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void leash(PlayerLeashEntityEvent e) {
    if (deny(e.getPlayer(), e.getEntity().getLocation(), "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void mount(EntityMountEvent e) {
    if (e.getEntity() instanceof Player p
        && deny(
            p, e.getMount().getLocation(), e.getMount() instanceof Boat ? "transport" : "entities"))
      e.setCancelled(true);
  }

  @EventHandler
  public void ride(VehicleEnterEvent e) {
    if (deny(
        e.getEntered(),
        e.getVehicle().getLocation(),
        e.getVehicle() instanceof Boat ? "transport" : "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void hit(VehicleDamageEvent e) {
    if (deny(
        e.getAttacker(),
        e.getVehicle().getLocation(),
        e.getVehicle() instanceof Boat ? "transport" : "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void destroy(VehicleDestroyEvent e) {
    if (deny(
        e.getAttacker(),
        e.getVehicle().getLocation(),
        e.getVehicle() instanceof Boat ? "transport" : "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void damage(EntityDamageByEntityEvent e) {
    Entity target = e.getEntity(), source = e.getDamageSource().getCausingEntity();
    Location l = target.getLocation();
    if (target instanceof Player) {
      if ((source instanceof Player
              || source instanceof Tameable
              || e.getDamager() instanceof TNTPrimed
              || e.getDamager() instanceof Projectile)
          && (disabled(l, "pvp") || source != null && disabled(source.getLocation(), "pvp")))
        e.setCancelled(true);
    } else if (!(target instanceof Enemy)
        && deny(source, l, target instanceof Boat ? "transport" : "entities")) e.setCancelled(true);
  }

  @EventHandler
  public void potion(PotionSplashEvent e) {
    for (var t : e.getAffectedEntities())
      if (!(t instanceof Enemy) && at(t.getLocation()) != null) e.setIntensity(t, 0);
  }

  @EventHandler
  public void cloud(AreaEffectCloudApplyEvent e) {
    e.getAffectedEntities().removeIf(t -> !(t instanceof Enemy) && at(t.getLocation()) != null);
  }

  @EventHandler
  public void fish(PlayerFishEvent e) {
    if (deny(e.getPlayer(), e.getHook().getLocation(), "fishing")
        || e.getCaught() != null && deny(e.getPlayer(), e.getCaught().getLocation(), "entities"))
      e.setCancelled(true);
  }

  @EventHandler(ignoreCancelled = true)
  public void walk(PlayerMoveEvent e) {
    var to = e.getTo();
    var from = e.getFrom();
    if (to == null || to.getBlockX() == from.getBlockX() && to.getBlockZ() == from.getBlockZ())
      return;
    if (deny(e.getPlayer(), to, "visit")) e.setCancelled(true);
    else app.activity(e.getPlayer(), to);
  }

  boolean privateTarget(Entity entity, Location l) {
    Island i = at(l);
    return i != null
        && !i.starter()
        && (!(entity instanceof Player p)
            || !(i.owner.equals(p.getUniqueId())
                || Set.of("ADMIN", "MEMBER").contains(i.role(p.getUniqueId()))));
  }

  void reject(Cancellable e, Entity entity) {
    e.setCancelled(true);
    if (entity instanceof Player p) p.sendMessage(app.message(p, "NO_SAFE_LOCATION"));
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void createPortal(PortalCreateEvent e) {
    if (e.getReason() == PortalCreateEvent.CreateReason.END_PLATFORM) return;
    boolean pair = e.getReason() == PortalCreateEvent.CreateReason.NETHER_PAIR;
    for (var b : e.getBlocks()) {
      if (pair
          ? privateTarget(e.getEntity(), b.getLocation())
          : deny(e.getEntity(), b.getLocation(), "place")) {
        reject(e, e.getEntity());
        return;
      }
    }
  }

  boolean exit(Player p, Location l) {
    return l != null
        && l.getY() >= l.getWorld().getMinHeight()
        && l.getY() < l.getWorld().getMaxHeight()
        && l.getWorld().getWorldBorder().isInside(l)
        && !privateTarget(p, l);
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void tp(PlayerTeleportEvent e) {
    if (e.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
        && !exit(e.getPlayer(), e.getTo())) {
      reject(e, e.getPlayer());
      return;
    }
    if (deny(e.getPlayer(), e.getTo(), "visit")) e.setCancelled(true);
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void portal(PlayerPortalEvent e) {
    if (e.getCause() != PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) return;
    var l = e.getTo();
    if (l == null
        || l.getWorld() != app.nether() && l.getWorld() != app.world()
        || privateTarget(e.getPlayer(), l)) {
      reject(e, e.getPlayer());
      return;
    }
  }

  @EventHandler
  public void respawn(PlayerRespawnEvent e) {
    if ((e.isBedSpawn() || e.isAnchorSpawn())
        && !deny(e.getPlayer(), e.getRespawnLocation(), "visit")) return;
    var u = e.getPlayer().getUniqueId();
    var i = app.journey.own(u);
    try {
      if (i != null && app.journey.trip(u).completed()) {
        e.setRespawnLocation(app.safe(i));
        return;
      }
    } catch (Exception ignored) {
    }
    try {
      e.setRespawnLocation(app.safeStart());
    } catch (Exception ex) {
      app.getLogger().warning("No safe respawn " + u);
    }
  }

  @EventHandler
  public void quit(PlayerQuitEvent e) {
    var id = e.getPlayer().getUniqueId();
    last.remove(id);
    notices.remove(id);
    bypassLog.remove(id);
    app.leave(id);
  }

  void check(Player p) {
    var i = at(p.getLocation());
    if (i != null && deny(p, p.getLocation(), "visit")) {
      p.leaveVehicle();
      try {
        if (!p.teleport(app.safeStart())) p.kickPlayer("ARCH / NO_SAFE_LOCATION");
      } catch (IllegalStateException ex) {
        p.kickPlayer("ARCH / NO_SAFE_LOCATION");
      }
      return;
    }
    var old = last.put(p.getUniqueId(), i);
    if (i != old) {
      var v = i == null ? old : i;
      p.sendMessage("§3" + (i == null ? "− " : "+ ") + v.name + " §7— " + app.owner(v, p));
    }
  }
}
