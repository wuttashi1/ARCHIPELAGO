package arch.server;

import static arch.server.Archipelago.*;

import arch.Plot;
import arch.Plot.Point;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.EquipmentSlot;

final class Commons implements Listener {
  final Archipelago a;
  final List<Plot> plots = new ArrayList<>();
  final Map<UUID, List<Point>> drawing = new HashMap<>();
  final Set<UUID> showing = new HashSet<>();

  Commons(Archipelago app) {
    a = app;
    load();
  }

  final Set<String> builders = new HashSet<>();
  final Map<UUID, Set<String>> extra = new HashMap<>();

  void loadAccess() {
    builders.clear();
    for (String entry : a.getConfig().getStringList(StarterAccess.BUILDERS))
      builders.add(entry.toLowerCase(Locale.ROOT));
    extra.clear();
    var section = a.getConfig().getConfigurationSection(StarterAccess.EXTRA);
    if (section != null)
      for (String id : section.getKeys(false)) {
        try {
          var set = new HashSet<>(section.getStringList(id));
          set.retainAll(StarterAccess.RIGHTS);
          set.remove("build");
          if (!set.isEmpty()) extra.put(UUID.fromString(id), Set.copyOf(set));
        } catch (IllegalArgumentException ex) {
          a.getLogger().warning("Invalid starter access UUID " + id);
        }
      }
  }

  boolean trusted(UUID id, String name) {
    return builders.contains(id.toString())
        || name != null && builders.contains(name.toLowerCase(Locale.ROOT));
  }

  void load() {
    loadAccess();
    plots.clear();
    for (String line : a.getConfig().getStringList("starter-island.commons"))
      plots.add(Plot.parse(line));
  }

  int hours() {
    return Math.clamp(a.getConfig().getInt("starter-island.build-hours", 24), 0, 100000);
  }

  boolean builder(Player p) {
    return trusted(p.getUniqueId(), p.getName())
        || StarterAccess.earned(a.db.player(p.getUniqueId()).seconds, hours());
  }

  boolean zone(Location l) {
    if (l == null || l.getWorld() != a.world()) return false;
    var i = a.ocean.find(l, false, a.buffer);
    return i != null
        && i.state.equals("STARTER")
        && plots.stream()
            .anyMatch(t -> t.island().equals(i.id) && t.has(l.getBlockX(), l.getBlockZ()));
  }

  static boolean chest(Block b) {
    return b.getType() == Material.CHEST
        || b.getType() == Material.BARREL
        || b.getType() == Material.TRAPPED_CHEST;
  }

  boolean share(Block b) {
    if (!chest(b) || !zone(b.getLocation())) return false;
    if (b.getState() instanceof Chest c && c.getInventory() instanceof DoubleChestInventory pair)
      return zone(pair.getLeftSide().getLocation()) && zone(pair.getRightSide().getLocation());
    return true;
  }

  boolean harvest(Block b) {
    Material m = b.getType();
    if (m.name().endsWith("_LOG") && !m.name().startsWith("STRIPPED_")
        || Tag.LEAVES.isTagged(m)
        || m == Material.MELON
        || m == Material.PUMPKIN) return true;
    return switch (m) {
      case WHEAT,
          CARROTS,
          POTATOES,
          BEETROOTS,
          NETHER_WART,
          COCOA,
          SWEET_BERRY_BUSH,
          TORCHFLOWER_CROP,
          PITCHER_CROP ->
          b.getBlockData() instanceof Ageable crop && crop.getAge() == crop.getMaximumAge();
      case SUGAR_CANE, BAMBOO -> b.getRelative(BlockFace.DOWN).getType() == m;
      default -> false;
    };
  }

  boolean allowed(Player p, Location l, String action) {
    var rights = extra.getOrDefault(p.getUniqueId(), Set.of());
    if (StarterAccess.allows(action, builder(p), rights)) return true;
    if (action.equals("containers"))
      return p.hasPermission("archipelago.admin.panel") || share(l.getBlock());
    return action.equals("break") && zone(l) && harvest(l.getBlock());
  }

  void store(Player p) {
    perm(p, "admin.panel");
    require(plots.size() < 21);
    var s = a.ocean.starter();
    require(s != null);
    var list = drawing.get(p.getUniqueId());
    require(list != null && list.size() >= 3);
    for (Point v : list) require(s.survey.near(v.x(), v.z(), a.buffer));
    Plot t = new Plot(s.id, list);
    plots.add(t);
    persist(p);
    drawing.remove(p.getUniqueId());
    showing.add(p.getUniqueId());
  }

  void persist(Player p) {
    a.getConfig().set("starter-island.commons", plots.stream().map(Plot::encode).toList());
    a.saveConfig();
    a.db.log("COMMONS " + p.getUniqueId() + " " + plots.size());
  }

  void add(Player p, Location l) {
    perm(p, "admin.panel");
    var s = a.ocean.starter();
    var list = drawing.get(p.getUniqueId());
    require(s != null && s == a.ocean.find(l, false, a.buffer) && list != null && list.size() < 64);
    var v = new Point(l.getBlockX(), l.getBlockZ());
    if (!list.contains(v)) list.add(v);
    p.sendMessage("§b◆ " + list.size() + " §7· " + v.x() + " / " + v.z() + "  §f/arch zone");
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void mark(PlayerInteractEvent e) {
    Player p = e.getPlayer();
    var list = drawing.get(p.getUniqueId());
    if (list == null
        || !p.hasPermission("archipelago.admin.panel")
        || p.getInventory().getItemInMainHand().getType() != Material.STICK) return;
    e.setCancelled(true);
    if (e.getHand() != EquipmentSlot.HAND) return;
    if (e.getAction() == Action.LEFT_CLICK_BLOCK && !list.isEmpty()) {
      list.removeLast();
      p.sendMessage("§7Вершин · " + list.size());
    }
    if (e.getAction() == Action.RIGHT_CLICK_BLOCK)
      try {
        add(p, e.getClickedBlock().getLocation());
      } catch (Exception ex) {
        p.sendMessage("§cВыберите блок на стартовом острове. До 64 точек.");
      }
  }

  @EventHandler
  public void quit(PlayerQuitEvent e) {
    UUID u = e.getPlayer().getUniqueId();
    drawing.remove(u);
    showing.remove(u);
  }

  void outline(Player p, List<Point> v) {
    if (v.isEmpty()) return;
    Point prev = v.getLast();
    int limit = 220;
    var l = p.getLocation();
    for (Point b : v) {
      int dx = b.x() - prev.x(),
          dz = b.z() - prev.z(),
          n = Math.max(1, Math.max(Math.abs(dx), Math.abs(dz)));
      for (int k = 0; k < n; k += Math.max(1, n / 32)) {
        double x = prev.x() + .5 + dx * (double) k / n, z = prev.z() + .5 + dz * (double) k / n;
        if (Math.abs(x - l.getX()) > 55 || Math.abs(z - l.getZ()) > 55) continue;
        p.spawnParticle(
            k == 0 ? Particle.END_ROD : Particle.HAPPY_VILLAGER,
            x,
            l.getY() + .25,
            z,
            1,
            0,
            0,
            0,
            0);
        if (--limit == 0) return;
      }
      prev = b;
    }
  }

  void tick() {
    for (Player p : Bukkit.getOnlinePlayers()) {
      var id = p.getUniqueId();
      if (p.getWorld() != a.world()) continue;
      if (drawing.containsKey(id)) outline(p, drawing.get(id));
      if (showing.contains(id))
        for (var plot : plots)
          if (a.ocean.starter() != null && a.ocean.starter().id.equals(plot.island()))
            outline(p, plot.points());
    }
  }
}
