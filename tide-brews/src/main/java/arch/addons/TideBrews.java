package arch.addons;

import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionType;
import org.bukkit.util.BoundingBox;

public final class TideBrews extends JavaPlugin implements Listener {
  private NamespacedKey drink, base, temporary, until, modifier;
  private int minutes;
  private static final int NORMAL = 180, STEP = 10, MIN = 50, MAX = 225;
  private static final int small = NORMAL - STEP, large = NORMAL + STEP;

  static int clamp(int height) {
    return Math.clamp(height, MIN, MAX);
  }

  static String blocks(int height) {
    return String.format(Locale.ROOT, "%.2f", height / 100.0).replace('.', ',');
  }

  private final Map<String, NamespacedKey> recipes = new LinkedHashMap<>();
  private final Set<UUID> blocked = new HashSet<>();

  private NamespacedKey key(String id) {
    return new NamespacedKey(this, id);
  }

  public void onEnable() {
    saveDefaultConfig();
    drink = key("drink");
    base = key("height");
    temporary = key("height_shift");
    until = key("until");
    modifier = key("scale");
    minutes = Math.clamp(getConfig().getInt("duration-minutes", 15), 1, 1440);
    for (boolean shrink : new boolean[] {true, false}) {
      String id = shrink ? "small" : "large";
      String name = shrink ? "§bМорская роса" : "§6Солнечный прилив";
      int color = shrink ? 0x46d6ca : 0xffae4e;
      int percent = shrink ? small : large;
      ItemStack basic = bottle(id, name, color, percent, minutes);
      add(
          new ShapelessRecipe(key(id), basic)
              .addIngredient(Material.HONEY_BOTTLE)
              .addIngredient(shrink ? Material.RED_MUSHROOM : Material.GOLDEN_CARROT)
              .addIngredient(shrink ? Material.RABBIT_FOOT : Material.BLAZE_POWDER));
      String fixed = id + "_fixed";
      add(
          new ShapelessRecipe(key(fixed), bottle(fixed, name + " §d✦", color, percent, 0))
              .addIngredient(new RecipeChoice.ExactChoice(basic))
              .addIngredient(2, Material.DIAMOND)
              .addIngredient(Material.NETHERITE_INGOT)
              .addIngredient(Material.AMETHYST_SHARD));
    }
    add(
        new ShapelessRecipe(
                key("normal"), bottle("normal", "§fЧистый горизонт", 0xc6f3ff, NORMAL, 0))
            .addIngredient(Material.HONEY_BOTTLE)
            .addIngredient(Material.MILK_BUCKET)
            .addIngredient(Material.SUGAR));
    Bukkit.getPluginManager().registerEvents(this, this);
    for (var p : Bukkit.getOnlinePlayers()) join(p);
    Bukkit.getScheduler()
        .runTaskTimer(
            this,
            () -> {
              for (var p : Bukkit.getOnlinePlayers()) {
                var data = p.getPersistentDataContainer();
                if (data.has(until, PersistentDataType.LONG) || blocked.contains(p.getUniqueId()))
                  refresh(p);
              }
            },
            20L,
            20L);
    getLogger()
        .info(
            "Active recipes: " + recipes.size() + " · step 0.10 · 0.50–2.25 · " + minutes + " min");
  }

  private void add(ShapelessRecipe r) {
    if (!Bukkit.addRecipe(r)) throw new IllegalStateException("Duplicate recipe " + r.getKey());
    recipes.put(r.getKey().getKey(), r.getKey());
  }

  private ItemStack bottle(String id, String name, int rgb, int percent, int duration) {
    var item = new ItemStack(Material.POTION);
    var meta = (PotionMeta) item.getItemMeta();
    meta.setBasePotionType(PotionType.MUNDANE);
    meta.setColor(Color.fromRGB(rgb));
    meta.setDisplayName(name);
    meta.setEnchantmentGlintOverride(duration == 0 && percent != NORMAL);
    String time =
        percent == NORMAL
            ? "Сбрасывает оба эффекта"
            : duration == 0
                ? "Постоянно · эффект складывается"
                : duration + " мин · новая доза продлевает эффект";
    meta.setLore(
        List.of(
            "§7Рост §f"
                + (percent == NORMAL ? "1,80" : percent == small ? "−0,10" : "+0,10")
                + " блока",
            "§7" + time,
            "§8Пределы 0,50–2,25 · /brews"));
    meta.getPersistentDataContainer().set(drink, PersistentDataType.STRING, id);
    item.setItemMeta(meta);
    return item;
  }

  private void join(Player p) {
    var data = p.getPersistentDataContainer();
    // Convert pre-stacking percentage data once without changing an existing player's height.
    if (data.has(key("base"), PersistentDataType.INTEGER)
        || data.has(key("temporary"), PersistentDataType.INTEGER)) {
      int old =
          clamp(
              (int)
                  Math.round(
                      data.getOrDefault(key("base"), PersistentDataType.INTEGER, 100) * 1.8));
      data.set(base, PersistentDataType.INTEGER, old);
      if (data.has(key("temporary"), PersistentDataType.INTEGER))
        data.set(
            temporary,
            PersistentDataType.INTEGER,
            clamp((int) Math.round(data.get(key("temporary"), PersistentDataType.INTEGER) * 1.8))
                - old);
      data.remove(key("base"));
      data.remove(key("temporary"));
    }
    p.discoverRecipes(recipes.values());
    refresh(p);
  }

  @EventHandler
  public void login(PlayerJoinEvent e) {
    join(e.getPlayer());
  }

  @EventHandler
  public void leave(PlayerQuitEvent e) {
    blocked.remove(e.getPlayer().getUniqueId());
  }

  @EventHandler
  public void respawn(PlayerRespawnEvent e) {
    Bukkit.getScheduler()
        .runTask(
            this,
            () -> {
              if (e.getPlayer().isOnline()) refresh(e.getPlayer());
            });
  }

  private String drinkId(PlayerItemConsumeEvent e) {
    var item = e.getItem();
    if (item.getType() != Material.POTION || !item.hasItemMeta()) return null;
    String id =
        item.getItemMeta().getPersistentDataContainer().get(drink, PersistentDataType.STRING);
    return id != null && recipes.containsKey(id) ? id : null;
  }

  private int baseHeight(Player p) {
    return clamp(
        p.getPersistentDataContainer().getOrDefault(base, PersistentDataType.INTEGER, NORMAL));
  }

  private int height(Player p) {
    var data = p.getPersistentDataContainer();
    return clamp(
        baseHeight(p)
            + (data.getOrDefault(until, PersistentDataType.LONG, 0L) > System.currentTimeMillis()
                ? data.getOrDefault(temporary, PersistentDataType.INTEGER, 0)
                : 0));
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void checkLimit(PlayerItemConsumeEvent e) {
    String id = drinkId(e);
    if (id == null || id.equals("normal")) return;
    Player p = e.getPlayer();
    int current = id.endsWith("_fixed") ? baseHeight(p) : height(p);
    int delta = id.startsWith("small") ? -STEP : STEP;
    if (clamp(current + delta) == current) {
      e.setCancelled(true);
      p.sendMessage("§6◆ §7Достигнут предел роста. Напиток сохранён.");
    }
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void consume(PlayerItemConsumeEvent e) {
    String id = drinkId(e);
    if (id == null) return;
    var p = e.getPlayer();
    int delta = id.startsWith("small") ? -STEP : STEP;
    if (id.equals("normal")) set(p, NORMAL, 0);
    else if (id.endsWith("_fixed")) {
      var data = p.getPersistentDataContainer();
      int old = baseHeight(p), next = clamp(old + delta);
      int moved = clamp(height(p) + next - old);
      data.set(base, PersistentDataType.INTEGER, next);
      if (data.has(temporary, PersistentDataType.INTEGER))
        data.set(temporary, PersistentDataType.INTEGER, moved - next);
      if (refresh(p)) status(p);
    } else set(p, clamp(height(p) + delta), minutes);
  }

  private void set(Player p, int value, int duration) {
    var data = p.getPersistentDataContainer();
    if (duration == 0) {
      if (value == NORMAL) data.remove(base);
      else data.set(base, PersistentDataType.INTEGER, value);
      data.remove(temporary);
      data.remove(until);
    } else {
      data.set(temporary, PersistentDataType.INTEGER, value - baseHeight(p));
      data.set(until, PersistentDataType.LONG, System.currentTimeMillis() + duration * 60000L);
    }
    if (refresh(p)) status(p);
  }

  // An expiring shrinking drink must not push the player into solid blocks.
  private boolean fits(Player p, double factor) {
    if (factor <= 1) return true;
    var b = p.getBoundingBox();
    double x = b.getCenterX(), z = b.getCenterZ(), r = b.getWidthX() * factor / 2;
    var next =
        new BoundingBox(
            x - r, b.getMinY() + .001, z - r, x + r, b.getMinY() + b.getHeight() * factor, z + r);
    var world = p.getWorld();
    for (int i = (int) Math.floor(next.getMinX()); i <= Math.floor(next.getMaxX()); i++)
      for (int k = (int) Math.floor(next.getMinZ()); k <= Math.floor(next.getMaxZ()); k++) {
        if (!world.isChunkLoaded(i >> 4, k >> 4)) return false;
        for (int j = (int) Math.floor(next.getMinY()); j <= Math.floor(next.getMaxY()); j++) {
          if (j < world.getMinHeight() || j >= world.getMaxHeight()) continue;
          var block = world.getBlockAt(i, j, k);
          if (!block.isPassable() && block.getBoundingBox().overlaps(next)) return false;
        }
      }
    return true;
  }

  private boolean refresh(Player p) {
    var data = p.getPersistentDataContainer();
    long end = data.getOrDefault(until, PersistentDataType.LONG, 0L);
    boolean expired = end != 0 && end <= System.currentTimeMillis();
    if (expired) {
      data.remove(until);
      data.remove(temporary);
    }
    int target = height(p);
    var a = p.getAttribute(Attribute.SCALE);
    if (a == null) return false;
    var prior =
        a.getModifiers().stream().filter(m -> modifier.equals(m.getKey())).findFirst().orElse(null);
    double factor = target / (double) NORMAL;
    double current = prior == null ? 1 : 1 + prior.getAmount();
    if (Math.abs(factor - current) > .0001) {
      if (!fits(p, factor / current)) {
        if (blocked.add(p.getUniqueId()))
          p.sendMessage("§6◆ §7Для смены роста выйдите на свободное место.");
        return false;
      }
      if (prior != null) a.removeModifier(prior);
      if (factor != 1)
        a.addModifier(
            new AttributeModifier(
                modifier,
                factor - 1,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                EquipmentSlotGroup.ANY));
    }
    if (blocked.remove(p.getUniqueId()) || expired)
      p.sendMessage("§3◆ §7Рост §b" + blocks(target) + " блока");
    return true;
  }

  private void status(Player p) {
    var data = p.getPersistentDataContainer();
    long left = data.getOrDefault(until, PersistentDataType.LONG, 0L) - System.currentTimeMillis();
    p.sendMessage(
        "§3◆ §7Рост §b"
            + blocks(height(p))
            + " блока §8· §7Постоянный §f"
            + blocks(baseHeight(p))
            + (left > 0 ? " §8· §7Ещё " + ((left + 59999) / 60000) + " мин" : "")
            + " §8· §7/brews");
    if (blocked.contains(p.getUniqueId())) p.sendMessage("§7Смена роста ожидает свободного места.");
  }

  public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
    if (c.getName().equals("brews")) {
      s.sendMessage("§3◆ §fНапитки §8· §7Верстак, любой порядок. Базовые на " + minutes + " мин.");
      s.sendMessage(
          "§bМорская роса §7" + "−0,10 §8› §fБутылочка мёда, красный гриб, кроличья лапка");
      s.sendMessage(
          "§6Солнечный прилив §7"
              + "+0,10 §8› §fБутылочка мёда, золотая морковь, огненный порошок");
      s.sendMessage(
          "§d✦ Постоянный §8› §fГотовый напиток, 2 алмаза, незеритовый слиток, осколок аметиста");
      s.sendMessage("§fЧистый горизонт §71,80 §8› §fБутылочка мёда, ведро молока, сахар");
      return true;
    }
    if (args.length == 0 && s instanceof Player p) {
      status(p);
      return true;
    }
    if (!s.hasPermission("tidebrews.admin")) {
      s.sendMessage("§7Только для администратора.");
      return true;
    }
    if (args.length < 2 || args.length > 3) return false;
    var p = Bukkit.getPlayerExact(args[0]);
    if (p == null) {
      s.sendMessage("Игрок не в сети");
      return true;
    }
    int value =
        switch (args[1]) {
          case "small" -> small;
          case "large" -> large;
          case "normal" -> NORMAL;
          default -> -1;
        };
    if (value < 0 || args.length == 3 && (value == NORMAL || !args[2].matches("[1-9][0-9]{0,3}")))
      return false;
    int duration = args.length == 3 ? Integer.parseInt(args[2]) : 0;
    if (duration > 1440) return false;
    set(p, value, duration);
    s.sendMessage(
        "§3◆ §f"
            + p.getName()
            + " §8· §b"
            + blocks(value)
            + " блока §7"
            + (duration > 0 ? duration + " мин" : "базовый"));
    return true;
  }

  public List<String> onTabComplete(CommandSender s, Command c, String a, String[] args) {
    if (!s.hasPermission("tidebrews.admin") || c.getName().equals("brews")) return List.of();
    return args.length == 1
        ? null
        : args.length == 2 ? List.of("small", "normal", "large") : List.of();
  }

  public void onDisable() {
    for (var key : recipes.values()) Bukkit.removeRecipe(key);
    for (var p : Bukkit.getOnlinePlayers()) {
      var a = p.getAttribute(Attribute.SCALE);
      if (a != null)
        for (var m : a.getModifiers()) if (m.getKey().equals(modifier)) a.removeModifier(m);
    }
  }
}
