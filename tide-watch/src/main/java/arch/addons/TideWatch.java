package arch.addons;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class TideWatch extends JavaPlugin implements Listener {
  private final Set<UUID> watching = new HashSet<>();
  private final Map<UUID, Long> cooldown = new ConcurrentHashMap<>();
  private final LinkedHashMap<String, String> recent = new LinkedHashMap<>(16384, .75f, true);
  private final Queue<String> queue = new ArrayBlockingQueue<>(32768);
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private volatile boolean antispam;
  private Path file;

  public void onEnable() {
    saveDefaultConfig();
    file = getDataFolder().toPath().resolve("edits.log");
    antispam = getConfig().getBoolean("antispam", true);
    try {
      if (Files.isRegularFile(file) && Files.size(file) < 12000000)
        try (var lines = Files.lines(file)) {
          lines.forEach(
              s -> {
                int cut = s.indexOf(' ');
                if (cut > 0) remember(s.substring(0, cut), s.substring(cut + 1));
              });
        }
    } catch (Exception e) {
      getLogger().warning(e.toString());
    }
    Bukkit.getPluginManager().registerEvents(this, this);
    Bukkit.getScheduler()
        .runTaskTimer(
            this,
            () -> {
              antispam = getConfig().getBoolean("antispam", true);
              if (!queue.isEmpty()) writer.execute(this::flush);
            },
            40,
            40);
  }

  public void onDisable() {
    writer.shutdown();
    try {
      if (writer.awaitTermination(10, TimeUnit.SECONDS)) flush();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void remember(String key, String entry) {
    recent.put(key, entry);
    if (recent.size() > 16384) recent.pollFirstEntry();
  }

  private void flush() {
    List<String> lines = new ArrayList<>();
    for (String line; (line = queue.poll()) != null; ) lines.add(line);
    if (lines.isEmpty()) return;
    try {
      if (Files.exists(file) && Files.size(file) > 8000000)
        Files.move(
            file, file.resolveSibling("edits.previous.log"), StandardCopyOption.REPLACE_EXISTING);
      Files.write(file, lines, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    } catch (Exception e) {
      getLogger().severe("Unable to append edits: " + e);
    }
  }

  private String key(Block b) {
    return b.getWorld().getUID() + "/" + b.getX() + "/" + b.getY() + "/" + b.getZ();
  }

  private void record(Player p, Block b, String op) {
    if (!getConfig().getBoolean("audit", true)) return;
    String k = key(b),
        entry =
            Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                + " "
                + p.getName()
                + " "
                + op
                + " "
                + b.getType();
    remember(k, entry);
    if (!queue.offer(k + " " + entry + " " + p.getUniqueId()))
      getLogger().warning("Edit queue full");
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void placed(BlockPlaceEvent e) {
    record(e.getPlayer(), e.getBlock(), "+");
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void broken(BlockBreakEvent e) {
    record(e.getPlayer(), e.getBlock(), "-");
  }

  @EventHandler
  public void leave(PlayerQuitEvent e) {
    UUID u = e.getPlayer().getUniqueId();
    watching.remove(u);
    cooldown.remove(u);
  }

  @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
  public void chat(AsyncPlayerChatEvent e) {
    if (!antispam) return;
    long now = System.nanoTime();
    Long last = cooldown.put(e.getPlayer().getUniqueId(), now);
    if (last != null && now - last < 800000000L) e.setCancelled(true);
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void inspect(PlayerInteractEvent e) {
    var p = e.getPlayer();
    if (!watching.contains(p.getUniqueId())
        || !p.hasPermission("tidewatch.inspect")
        || e.getClickedBlock() == null) return;
    e.setCancelled(true);
    if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
    Block b = e.getClickedBlock();
    if (e.getAction() == Action.LEFT_CLICK_BLOCK) b = b.getRelative(e.getBlockFace());
    p.sendMessage(
        "§b◆ "
            + b.getX()
            + " "
            + b.getY()
            + " "
            + b.getZ()
            + " §7"
            + recent.getOrDefault(key(b), "Нет свежих записей"));
  }

  public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (sender instanceof Player p && p.hasPermission("tidewatch.inspect")) {
      if (watching.add(p.getUniqueId()))
        p.sendMessage("§bИнспектор · ПКМ по блоку, ЛКМ для соседней клетки. /watchblock — выйти.");
      else {
        watching.remove(p.getUniqueId());
        p.sendMessage("§7Инспектор выключен");
      }
    }
    return true;
  }
}
