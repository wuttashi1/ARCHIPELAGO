package arch.addons;

import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class HavenRules extends JavaPlugin implements Listener {
  public void onEnable() {
    saveDefaultConfig();
    Bukkit.getPluginManager().registerEvents(this, this);
    Bukkit.getScheduler()
        .runTaskTimer(
            this,
            () -> {
              for (Player p : Bukkit.getOnlinePlayers()) stop(p);
            },
            1,
            5);
  }

  boolean roof(Block b) {
    return b != null
        && b.getY() >= 128
        && b.getWorld().getEnvironment() == World.Environment.NETHER
        && getConfig().getBoolean("nether-roof", true);
  }

  boolean end(Player p) {
    return p.getWorld().getEnvironment() == World.Environment.THE_END
        && getConfig().getBoolean("end-wings", true);
  }

  void stop(Player p) {
    if (p.isGliding() && end(p)) p.setGliding(false);
  }

  @EventHandler
  public void change(PlayerChangedWorldEvent e) {
    stop(e.getPlayer());
  }

  @EventHandler
  public void glide(EntityToggleGlideEvent e) {
    if (e.isGliding() && e.getEntity() instanceof Player p && end(p)) e.setCancelled(true);
  }

  @EventHandler
  public void place(BlockPlaceEvent e) {
    if (roof(e.getBlockPlaced())
        || e instanceof BlockMultiPlaceEvent multi
            && multi.getReplacedBlockStates().stream().anyMatch(b -> roof(b.getBlock())))
      e.setCancelled(true);
  }

  @EventHandler
  public void bucket(PlayerBucketEmptyEvent e) {
    if (roof(e.getBlock())) e.setCancelled(true);
  }

  @EventHandler
  public void portal(PortalCreateEvent e) {
    if (e.getBlocks().stream().anyMatch(b -> roof(b.getBlock()))) e.setCancelled(true);
  }

  @EventHandler
  public void entity(EntityPlaceEvent e) {
    if (roof(e.getEntity().getLocation().getBlock())) e.setCancelled(true);
  }

  @EventHandler
  public void fall(EntityChangeBlockEvent e) {
    if (roof(e.getBlock()) && !e.getTo().isAir()) e.setCancelled(true);
  }

  @EventHandler
  public void flow(BlockFromToEvent e) {
    if (roof(e.getToBlock())) e.setCancelled(true);
  }

  @EventHandler
  public void fire(BlockIgniteEvent e) {
    if (roof(e.getBlock())) e.setCancelled(true);
  }

  @EventHandler
  public void grow(StructureGrowEvent e) {
    if (e.getBlocks().stream().anyMatch(b -> roof(b.getBlock()))) e.setCancelled(true);
  }

  @EventHandler
  public void push(BlockPistonExtendEvent e) {
    if (roof(e.getBlock().getRelative(e.getDirection()))
        || e.getBlocks().stream().anyMatch(b -> roof(b.getRelative(e.getDirection()))))
      e.setCancelled(true);
  }

  @EventHandler
  public void retract(BlockPistonRetractEvent e) {
    if (roof(e.getBlock()) || e.getBlocks().stream().anyMatch(this::roof)) e.setCancelled(true);
  }

  @EventHandler
  public void dispenser(BlockDispenseEvent e) {
    if (roof(e.getBlock())
        || e.getBlock().getBlockData() instanceof org.bukkit.block.data.Directional d
            && roof(e.getBlock().getRelative(d.getFacing()))) e.setCancelled(true);
  }
}
