package arch.server;

import static arch.server.Archipelago.*;
import static arch.server.Ledger.Trip;
import static arch.server.Ocean.*;

import arch.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;

final class Journey extends Harbour implements Listener {
  static final String TP = "first-journey.one-time-teleport.", NAV = "first-journey.navigation.";

  record Timer(Player p, Location start, UUID starter, UUID destination, int until) {}

  final Map<UUID, Timer> timers = new HashMap<>();
  final Map<UUID, Long> confirm = new HashMap<>();
  final Set<UUID> transit = new HashSet<>();

  Journey(Archipelago app) {
    super(app);
  }

  boolean locked(UUID u) {
    return transit.contains(u)
        || timers.containsKey(u)
        || a.db.journeys.containsKey(u) && trip(u).status().equals("PENDING");
  }

  Trip trip(UUID u) {
    return a.db.journeys.get(u);
  }

  Island own(UUID u) {
    Trip t = trip(u);
    Island i = t == null ? null : a.ocean.all.get(t.island());
    return i != null && i.owner.equals(u) && i.published() ? i : null;
  }

  static boolean danger(Material m) {
    return switch (m) {
      case LAVA,
          FIRE,
          SOUL_FIRE,
          MAGMA_BLOCK,
          CACTUS,
          CAMPFIRE,
          SOUL_CAMPFIRE,
          POWDER_SNOW,
          SWEET_BERRY_BUSH,
          WITHER_ROSE ->
          true;
      default -> false;
    };
  }

  static boolean safe(Location l) {
    if (l == null
        || l.getWorld() == null
        || !l.getWorld().getWorldBorder().isInside(l)
        || l.getY() <= l.getWorld().getMinHeight()
        || l.getY() + 1 >= l.getWorld().getMaxHeight()) return false;
    var feet = l.getBlock();
    var floor = feet.getRelative(0, -1, 0);
    var m = floor.getType();
    if (!m.isSolid()
        || !m.isOccluding()
        || danger(m)
        || !feet.getType().isAir()
        || !feet.getRelative(0, 1, 0).getType().isAir()) return false;
    for (int x = -1; x <= 1; x++)
      for (int z = -1; z <= 1; z++)
        for (int y = -1; y < 2; y++) if (danger(feet.getRelative(x, y, z).getType())) return false;
    return true;
  }

  @EventHandler
  public void join(PlayerJoinEvent e) {
    Player p = e.getPlayer();
    UUID u = p.getUniqueId();
    if (trip(u) == null) {
      boolean legacy = p.hasPlayedBefore() || a.db.names.containsKey(u);
      a.db.trip(
          u,
          new Trip(
              null,
              legacy ? "REVOKED" : "AVAILABLE",
              legacy ? "legacy" : "first-arrival",
              false,
              legacy ? 2 : 0,
              false),
          null);
    }
    Trip arrival = trip(u);
    if (arrival.op().equals("first-arrival") && arrival.island() == null) {
      if (enabled("starter-island.teleport-on-first-join")) {
        try {
          var destination = a.safeStart();
          if (!p.teleport(destination)
              || p.getWorld() != destination.getWorld()
              || p.getLocation().distanceSquared(destination) > .5
              || !safe(p.getLocation()))
            throw new IllegalStateException("Unsafe or cancelled first arrival");
        } catch (Exception ex) {
          a.db.log("NO_SAFE_START " + u);
          p.kickPlayer(a.message(p, "NO_SAFE_LOCATION"));
          return;
        }
      }
      a.db.trip(u, arrival.change(arrival.status(), "join", false), null);
      p.sendMessage(a.message(p, "WELCOME"));
    }
    if (a.ocean.starter() == null && p.hasPermission("archipelago.admin.starter"))
      p.sendMessage(a.message(p, "SETUP_STARTER"));
    if (trip(u).status().equals("PENDING")) p.sendMessage(a.message(p, "PENDING"));
    if (own(u) != null) {
      boat(p);
      navigate(p);
    }
    if (trip(u).boat() == 1) a.db.log("Ambiguous boat grant " + u + " inspect inventory");
  }

  void owned(Island i) {
    UUID u = i.owner;
    Trip old = trip(u);
    if (old == null) old = new Trip(null, "REVOKED", "offline", false, 2, false);
    a.db.trip(
        u,
        new Trip(i.id, old.status(), old.op(), old.completed(), old.boat(), true),
        () -> {
          var p = Bukkit.getPlayer(u);
          if (p != null) {
            boat(p);
            navigate(p);
            sync(p);
          }
        });
  }

  void boat(Player p) {
    UUID u = p.getUniqueId();
    Trip t = trip(u);
    if (t == null
        || t.boat() != 0
        || !enabled("first-journey.starter-boat.enabled")
        || own(u) == null
        || p.getInventory().firstEmpty() < 0) return;
    a.db.trip(
        u,
        t.boat(1),
        () -> {
          if (!p.isOnline()
              || !p.getInventory().addItem(new ItemStack(Material.OAK_BOAT)).isEmpty()) {
            a.db.trip(u, trip(u).boat(0), null);
            return;
          }
          a.db.trip(u, trip(u).boat(2), null);
        });
  }

  void navigate(Player p) {
    var u = p.getUniqueId();
    var i = own(u);
    if (i == null || !enabled(NAV + "enabled")) return;
    var s = i.survey;
    if (!trip(u).tracking()) {
      p.setCompassTarget(p.getWorld().getSpawnLocation());
      return;
    }
    if (p.getWorld() != a.world()) {
      p.sendMessage(a.message(p, "PORTAL"));
      return;
    }
    Location loc = new Location(a.world(), s.sx() + .5, s.sy(), s.sz() + .5);
    if (enabled(NAV + "compass")) p.setCompassTarget(loc);
    double x = loc.getX() - p.getLocation().getX(), z = loc.getZ() - p.getLocation().getZ();
    String dir =
        List.of("S", "SE", "E", "NE", "N", "NW", "W", "SW")
            .get(Math.floorMod((int) Math.round(Math.atan2(x, z) * 4 / Math.PI), 8));
    p.sendMessage(
        "§b"
            + i.name
            + " · "
            + s.sx()
            + " "
            + s.sz()
            + " · "
            + dir
            + (enabled(NAV + "show-distance") ? " " + (int) Math.hypot(x, z) + "m" : ""));
  }

  String blocked(Player p) {
    var u = p.getUniqueId();
    Trip t = trip(u);
    if (t == null || own(u) == null) return "NO_ISLAND";
    if (!enabled("first-journey.enabled")
        || !enabled(TP + "enabled")
        || !p.hasPermission("archipelago.journey")
        || p.isDead()
        || p.isInsideVehicle()
        || !p.isOnline()) return "NOT_ALLOWED";
    if (!t.status().equals("AVAILABLE")) return t.status();
    if (p.getWorld() != a.world()) return "PORTAL";
    if (enabled(TP + "starter-island-only")
        && (a.ocean.starter() == null
            || !enabled("starter-island.enabled")
            || a.ocean.find(p.getLocation(), false, 0) != a.ocean.starter())) return "STARTER_ONLY";
    return "";
  }

  void begin(Player p, boolean yes) {
    UUID u = p.getUniqueId();
    String reason = blocked(p);
    if (!reason.isEmpty()) throw new IllegalStateException(reason);
    if (u.equals(a.imports.owner)
        || u.equals(a.landing.owner)
        || locked(u)
        || a.claims.active != null && a.claims.active.uid.equals(u))
      throw new IllegalStateException("BUSY");
    if (!yes || confirm.getOrDefault(u, 0L) < System.currentTimeMillis()) {
      confirm.put(u, System.currentTimeMillis() + 30000);
      p.sendMessage(a.message(p, "CONFIRM"));
      return;
    }
    confirm.remove(u);
    int seconds = Math.clamp(a.getConfig().getInt(TP + "countdown-seconds", 5), 1, 60);
    Island starter = a.ocean.starter();
    timers.put(
        u,
        new Timer(
            p,
            p.getLocation(),
            starter == null ? null : starter.id,
            own(u).id,
            a.ticks + 20 * seconds));
    p.sendMessage("§bARCH · " + seconds + "s");
  }

  void cancel(Player p) {
    UUID u = p.getUniqueId();
    if (transit.contains(u)) return;
    loading.remove(u);
    if (timers.remove(u) != null) p.sendMessage(a.message(p, "CANCELLED"));
    if (trip(u) != null && trip(u).status().equals("PENDING") && pending.remove(u))
      a.db.trip(u, trip(u).change("AVAILABLE", trip(u).op(), trip(u).completed()), () -> sync(p));
  }

  final Set<UUID> pending = new HashSet<>(), loading = new HashSet<>();

  void intent(UUID u, Timer t) {
    if (timers.get(u) != t) return;
    loading.remove(u);
    if (!valid(t)) {
      cancel(t.p);
      return;
    }
    String op = UUID.randomUUID().toString();
    pending.add(u);
    a.db.trip(u, trip(u).change("PENDING", op, trip(u).completed()), () -> finish(u, t, op));
  }

  boolean valid(Timer timer) {
    var p = timer.p;
    Island starter = a.ocean.starter();
    return blocked(p).isEmpty()
        && own(p.getUniqueId()).id.equals(timer.destination)
        && Objects.equals(timer.starter, starter == null ? null : starter.id)
        && (!enabled(TP + "cancel-on-movement")
            || timer.start.distanceSquared(p.getLocation()) < .01);
  }

  void tick() {
    for (var item : List.copyOf(timers.entrySet())) {
      var u = item.getKey();
      var t = item.getValue();
      var p = t.p;
      if (pending.contains(u)) continue;
      if (!valid(t)) {
        cancel(p);
        continue;
      }
      int left = t.until - a.ticks;
      if (left > 0) {
        if (left % 20 == 0) p.sendMessage("§b" + left / 20);
        continue;
      }
      if (loading.contains(u)) {
        if (left < -600) cancel(p);
        continue;
      }
      if (Claims.PAPER == null) {
        intent(u, t);
        continue;
      }
      loading.add(u);
      var s = own(u).survey;
      try {
        var future =
            (java.util.concurrent.CompletableFuture<?>)
                Claims.PAPER.invoke(a.world(), s.sx() >> 4, s.sz() >> 4, false);
        future.whenComplete(
            (chunk, error) ->
                a.main(
                    () -> {
                      if (timers.get(u) != t) return;
                      if (error != null || chunk == null) cancel(p);
                      else intent(u, t);
                    }));
      } catch (Exception ex) {
        cancel(p);
      }
    }
    if (a.ticks % 60 == 0)
      for (Player p : Bukkit.getOnlinePlayers()) {
        boat(p);
        if (own(p.getUniqueId()) != null && a.session(p.getUniqueId()).hello) {
          String next = blocked(p);
          var session = a.session(p.getUniqueId());
          if (!next.equals(session.journeyReason)) {
            session.journeyReason = next;
            sync(p);
          }
        }
      }
  }

  void finish(UUID u, Timer t, String op) {
    if (!pending.contains(u) || !op.equals(trip(u).op())) return;
    var p = t.p;
    if (!p.isOnline()
        || !p.hasPermission("archipelago.journey")
        || p.isDead()
        || p.isInsideVehicle()
        || own(u) == null
        || !own(u).id.equals(t.destination)
        || p.getWorld() != a.world()
        || !enabled(TP + "enabled")
        || !enabled("first-journey.enabled")
        || enabled(TP + "starter-island-only")
            && (a.ocean.starter() == null
                || !a.ocean.starter().id.equals(t.starter)
                || a.ocean.find(p.getLocation(), false, 0) != a.ocean.starter())
        || enabled(TP + "cancel-on-movement") && t.start.distanceSquared(p.getLocation()) >= .01) {
      cancel(p);
      return;
    }
    Location target;
    try {
      target = a.safe(own(u));
    } catch (Exception e) {
      cancel(p);
      p.sendMessage(a.message(p, "NO_SAFE_LOCATION"));
      return;
    }
    transit.add(u);
    pending.remove(u);
    timers.remove(u);
    try {
      boolean moved = p.teleport(target);
      if (!moved) {
        a.db.trip(u, trip(u).change("AVAILABLE", op, trip(u).completed()), () -> sync(p));
        p.sendMessage(a.message(p, "CANCELLED"));
        return;
      }
      if (p.getWorld() != target.getWorld()
          || p.getLocation().distanceSquared(target) > .5
          || own(u) == null
          || !own(u).id.equals(t.destination)) {
        p.sendMessage(a.message(p, "PENDING"));
        return;
      }
      complete(p, "USED");
    } finally {
      transit.remove(u);
    }
  }

  void complete(Player p, String state) {
    UUID u = p.getUniqueId();
    Trip t = trip(u);
    boolean announce = !t.completed() && a.isPublicIsland(t.island());
    a.db.trip(
        u,
        t.change(state, t.op(), true).track(false),
        () -> {
          if (announce) a.news(a.ocean.all.get(t.island()), IslandNewsEvent.Kind.ARRIVAL, u);
          if (p.isOnline()) {
            navigate(p);
            sync(p);
            p.sendMessage(a.message(p, "COMPLETED"));
          }
        });
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void walk(PlayerMoveEvent e) {
    Player p = e.getPlayer();
    UUID u = p.getUniqueId();
    var l = e.getTo();
    if (l == null || l.getWorld() != e.getFrom().getWorld() || l.distanceSquared(e.getFrom()) == 0)
      return;
    if (enabled(TP + "cancel-on-movement")
        && timers.containsKey(u)
        && (timers.get(u).start.getWorld() != l.getWorld()
            || timers.get(u).start.distanceSquared(l) > .01)) cancel(p);
    var i = own(u);
    if (i == null
        || trip(u).completed()
        || locked(u)
        || p.isFlying()
        || p.isInsideVehicle()
        || p.getGameMode() == GameMode.SPECTATOR
        || l.getWorld() != a.world()
        || !i.survey.contains(l.getBlockX(), l.getBlockZ())
        || l.getY() < 63
        || !safe(l)) return;
    if (l.getBlockY()
        != l.getWorld()
                .getHighestBlockYAt(
                    l.getBlockX(), l.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES)
            + 1) return;
    complete(
        p,
        enabled(TP + "consume-on-natural-arrival") && trip(u).status().equals("AVAILABLE")
            ? "EXPIRED"
            : trip(u).status());
  }

  @EventHandler(ignoreCancelled = true)
  public void hurt(EntityDamageEvent e) {
    if (enabled(TP + "cancel-on-damage") && e.getEntity() instanceof Player p) cancel(p);
  }

  @EventHandler
  public void leave(PlayerQuitEvent e) {
    cancel(e.getPlayer());
    confirm.remove(e.getPlayer().getUniqueId());
  }

  @EventHandler
  public void changed(PlayerChangedWorldEvent e) {
    cancel(e.getPlayer());
    navigate(e.getPlayer());
    sync(e.getPlayer());
  }

  @EventHandler(ignoreCancelled = true)
  public void teleport(PlayerTeleportEvent e) {
    cancel(e.getPlayer());
  }

  @EventHandler
  public void death(PlayerDeathEvent e) {
    cancel(e.getEntity());
  }

  void sync(Player p) {
    if (p.isOnline() && a.session(p.getUniqueId()).hello)
      a.send(p, new Wire(UUID.randomUUID(), "JOURNEY", summary(p)));
  }

  List<String> summary(Player p) {
    UUID u = p.getUniqueId();
    var i = own(u);
    Trip t = trip(u);
    if (i == null) return List.of("NEW");
    var s = i.survey;
    return List.of(
        a.row(i, p),
        "" + s.sx(),
        "" + s.sz(),
        t.status(),
        "" + t.completed(),
        "" + (t.tracking() && enabled(NAV + "enabled") && enabled(NAV + "hud")),
        blocked(p),
        "" + (p.getWorld() == a.world()),
        "" + enabled(NAV + "show-distance"),
        meta(i));
  }
}
