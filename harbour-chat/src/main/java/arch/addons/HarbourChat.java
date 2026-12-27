package arch.addons;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class HarbourChat extends JavaPlugin implements Listener {
  private final Set<UUID> global = ConcurrentHashMap.newKeySet();
  private int radius;

  public void onEnable() {
    saveDefaultConfig();
    radius = Math.clamp(getConfig().getInt("radius", 100), 1, 1000);
    Bukkit.getPluginManager().registerEvents(this, this);
    getLogger().info("Local chat " + radius + " blocks · global ! · local relay disabled");
  }

  @EventHandler(priority = EventPriority.HIGH)
  public void join(PlayerJoinEvent e) {
    if (e.getJoinMessage() != null) e.setJoinMessage("§8[§a+§8] §7" + e.getPlayer().getName());
    var p = e.getPlayer();
    Bukkit.getScheduler()
        .runTaskLater(
            this,
            () -> {
              if (p.isOnline())
                p.sendMessage(
                    "§3◆ §7Чат рядом §8· §b"
                        + radius
                        + " м   §8│   §6!§7текст всем   §8│   §b/brews §7напитки");
            },
            60L);
  }

  @EventHandler(priority = EventPriority.HIGH)
  public void quit(PlayerQuitEvent e) {
    global.remove(e.getPlayer().getUniqueId());
    if (e.getQuitMessage() != null) e.setQuitMessage("§8[§c−§8] §7" + e.getPlayer().getName());
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void chat(AsyncPlayerChatEvent e) {
    Player sender = e.getPlayer();
    String raw = ChatColor.stripColor(e.getMessage()).strip();
    boolean once = raw.startsWith("!");
    boolean broadcast = once || global.contains(sender.getUniqueId());
    String message = (once ? raw.substring(1) : raw).strip();
    if (message.isBlank()) {
      e.setCancelled(true);
      return;
    }
    if (broadcast) {
      e.setMessage(message);
      e.setFormat("§6Г §8│ §f%1$s §8› §f%2$s");
      return;
    }
    // Local messages must never reach global relays, even if everyone is nearby.
    e.setCancelled(true);
    var recipients = List.copyOf(e.getRecipients());
    Bukkit.getScheduler()
        .runTask(
            this,
            () -> {
              if (!sender.isOnline()) return;
              var origin = sender.getLocation();
              int heard = 0;
              String line = "§3Л §8│ §b" + sender.getName() + " §8› §7" + message;
              for (var p : recipients) {
                if (!p.isOnline()
                    || p.getWorld() != origin.getWorld()
                    || !p.canSee(sender)
                    || p.getLocation().distanceSquared(origin) > radius * radius) continue;
                p.sendMessage(line);
                if (!p.equals(sender)) heard++;
              }
              if (heard == 0)
                sender.sendMessage("§8Рядом никого нет. §6!§7текст §8— всем на сервере.");
            });
  }

  public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
    if (!(s instanceof Player p)) return false;
    UUID id = p.getUniqueId();
    if (args.length == 1 && args[0].equalsIgnoreCase("global")) global.add(id);
    else if (args.length == 1 && args[0].equalsIgnoreCase("local")) global.remove(id);
    else if (args.length != 0) return false;
    p.sendMessage(
        "§3◆ §f"
            + (global.contains(id)
                ? "Общий чат · сообщения видны всем и передаются в Discord"
                : "Локальный чат · " + radius + " м")
            + " §8│ §7/chat local §8· §7/chat global");
    return true;
  }

  public List<String> onTabComplete(CommandSender s, Command c, String l, String[] args) {
    return args.length == 1 ? List.of("local", "global") : List.of();
  }
}
