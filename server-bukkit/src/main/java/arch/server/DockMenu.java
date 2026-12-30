package arch.server;

import static arch.server.Archipelago.*;

import arch.Plot;
import arch.Wire;
import arch.server.Ocean.Island;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;

final class DockMenu implements Listener {
  final Archipelago a;
  final PlayerMenu directory;

  DockMenu(Archipelago app) {
    a = app;
    directory = new PlayerMenu(this);
  }

  static final String ADMIN = "admin.panel", TRUST = StarterAccess.BUILDERS;
  static final int[] SLOTS = {
    10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39,
    40, 41, 42, 43
  };

  record Prompt(long until, boolean admin, Consumer<String> input, Runnable back) {}

  final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();

  record View(UUID token, long expires, Page page, Prompt question) {}

  final Map<UUID, View> views = new HashMap<>();

  void expire() {
    long now = System.currentTimeMillis();
    views.values().removeIf(v -> now > v.expires);
    prompts.values().removeIf(q -> now > q.until);
  }

  void dismiss(UUID who) {
    views.remove(who);
    prompts.remove(who);
  }

  static String clean(String s) {
    return ChatColor.stripColor(s).replace('|', '·').replaceAll("\\p{C}", " ").strip();
  }

  void display(Page m, Prompt question, Wire wire) {
    var who = m.p.getUniqueId();
    dismiss(who);
    views.put(who, new View(wire.id(), System.currentTimeMillis() + 120000, m, question));
    a.send(m.p, wire);
  }

  void press(Player p, Wire w) {
    var who = p.getUniqueId();
    View v = views.get(who);
    require(
        w.fields().size() == 4
            && v != null
            && v.page.p == p
            && v.token.toString().equals(w.get(0)));
    views.remove(who);
    if (w.get(2).equals("CLOSE")) return;
    require(v.expires >= System.currentTimeMillis());
    if (v.page.admin) perm(p, ADMIN);
    String action = w.get(2);
    if (v.question != null) {
      require(action.equals("TEXT") || action.equals("CANCEL"));
      if (action.equals("TEXT")) {
        String text = w.get(3).strip();
        require(
            !text.isBlank()
                && text.length() <= 220
                && !text.contains("§")
                && !text.startsWith("/"));
        v.question.input.accept(text);
      }
      if (!views.containsKey(who)) v.question.back.run();
      return;
    }
    if (action.equals("SEARCH")) {
      require(
          v.page.admin
              && v.page.search != null
              && w.get(1).matches("[1-4]")
              && w.get(3).matches("[a-zA-Z0-9_]{0,16}"));
      v.page.search.accept(w.get(3), Integer.parseInt(w.get(1)));
      return;
    }
    int slot = Integer.parseInt(w.get(1));
    var callback = v.page.actions.get(slot);
    require(
        callback != null
            && (action.equals("L") || action.equals("R") && v.page.dual.contains(slot)));
    callback.accept(action.equals("R"));
  }

  class Page implements InventoryHolder {
    final Inventory bag;
    final String title;
    final Set<Integer> dual = new HashSet<>();
    final Map<Integer, String> labels = new TreeMap<>();

    void both(int slot, Consumer<Boolean> action) {
      dual.add(slot);
      actions.put(slot, action);
    }

    final Player p;
    final boolean admin;
    final Map<Integer, Consumer<Boolean>> actions = new HashMap<>();
    boolean used;
    String layout = "";
    BiConsumer<String, Integer> search;
    final Map<Integer, UUID> faces = new TreeMap<>();

    public Inventory getInventory() {
      return bag;
    }

    Page(Player player, boolean restricted, String name, Runnable back) {
      p = player;
      title = name;
      admin = restricted;
      if (admin) perm(p, ADMIN);
      bag = Bukkit.createInventory(this, 54, "§3§l◆ §8" + name);
      for (int k = 0; k < 54; k++)
        if (k < 9 || k >= 45 || k % 9 == 0 || k % 9 == 8)
          put(
              k,
              (k % 9 == 0 || k % 9 == 8)
                  ? Material.CYAN_STAINED_GLASS_PANE
                  : Material.GRAY_STAINED_GLASS_PANE,
              " ",
              null);
      if (back != null) put(45, Material.ARROW, "§bНазад", back);
      put(49, Material.OAK_DOOR, "§cЗакрыть", p::closeInventory);
      put(
          4,
          Material.HEART_OF_THE_SEA,
          "§b§lARCHIPELAGO",
          "§f" + name,
          "§7Наведите на предмет для подсказки");
    }

    void put(int k, Material m, String name, Runnable r, String... lore) {
      item(k, m, name, lore);
      if (r != null) actions.put(k, right -> r.run());
    }

    void put(int k, Material m, String name, String first, String second) {
      item(k, m, name, first, second);
    }

    void item(int k, Material m, String name, String... lore) {
      if (!name.isBlank() && !name.contains("§b§lARCHIPELAGO") && k != 49) {
        StringJoiner line = new StringJoiner("|");
        line.add(clean(name));
        for (String t : lore) line.add(clean(t));
        labels.put(k, line.toString());
      }
      var stack = new ItemStack(m);
      var meta = stack.getItemMeta();
      meta.setDisplayName("§f" + name);
      meta.setLore(Arrays.stream(lore).map(t -> "§7" + t).toList());
      meta.addItemFlags(ItemFlag.values());
      stack.setItemMeta(meta);
      bag.setItem(k, stack);
    }

    void head(int k, UUID u, String title, Runnable run, String... lore) {
      put(k, Material.PLAYER_HEAD, title, run, lore);
      faces.put(k, u);
      if (a.session(p.getUniqueId()).dock && a.session(p.getUniqueId()).directoryUI) return;
      var stack = bag.getItem(k);
      var meta = (SkullMeta) stack.getItemMeta();
      meta.setOwningPlayer(Bukkit.getOfflinePlayer(u));
      stack.setItemMeta(meta);
    }

    void toggle(int k, String title, boolean enabled, Runnable run, String... lore) {
      put(
          k,
          enabled ? Material.LIME_DYE : Material.GRAY_DYE,
          (enabled ? "§a✓ " : "§7× ") + title,
          run,
          lore);
    }

    void show() {
      UUID uid = p.getUniqueId();
      dismiss(uid);
      if (a.session(uid).dock) {
        var fields = new ArrayList<String>();
        fields.add(clean(title));
        if (a.session(uid).directoryUI) {
          if (!layout.isEmpty()) fields.add("@" + layout);
          if (!faces.isEmpty()) {
            StringJoiner line = new StringJoiner("|");
            line.add("@faces");
            faces.forEach((slot, id) -> line.add(slot + ":" + id));
            fields.add(line.toString());
          }
        }
        for (var e : labels.entrySet()) {
          int k = e.getKey();
          String material = bag.getItem(k).getType().name().toLowerCase(Locale.ROOT);
          fields.add(
              k
                  + "|"
                  + material
                  + "|"
                  + (dual.contains(k) ? 2 : actions.containsKey(k) ? 1 : 0)
                  + "|"
                  + e.getValue());
        }
        Wire wire = new Wire(UUID.randomUUID(), "MENU_PAGE", fields);
        try {
          wire.bytes();
        } catch (IllegalArgumentException tooLarge) {
          p.openInventory(bag);
          return;
        }
        p.closeInventory();
        display(this, null, wire);
        return;
      }
      p.openInventory(bag);
    }

    void pages(int n, int count, IntConsumer select) {
      if (n > 0) put(47, Material.PAPER, "Предыдущая страница", () -> select.accept(n - 1));
      if ((n + 1) * 28 < count)
        put(51, Material.MAP, "Следующая страница", () -> select.accept(n + 1));
    }
  }

  void exec(Player p, boolean admin, Runnable action) {
    if (!p.isOnline()) return;
    try {
      perm(p, "use");
      if (admin) perm(p, ADMIN);
      if (a.db.congested()) throw new IllegalStateException("BUSY");
      action.run();
    } catch (Exception ex) {
      p.closeInventory();
      p.sendMessage("§c◆ " + a.message(p, err(ex)));
    }
  }

  @EventHandler
  public void click(InventoryClickEvent e) {
    if (!(e.getView().getTopInventory().getHolder() instanceof Page m)) return;
    e.setCancelled(true);
    if (m.used
        || !m.p.equals(e.getWhoClicked())
        || !(e.getClick() == ClickType.LEFT || e.getClick() == ClickType.RIGHT)) return;
    var f = m.actions.get(e.getRawSlot());
    if (f == null) return;
    m.used = true;
    boolean right = e.isRightClick();
    a.main(
        () -> {
          if (!m.p.isOnline() || m.p.getOpenInventory().getTopInventory().getHolder() != m) return;
          m.used = false;
          exec(m.p, m.admin, () -> f.accept(right));
        });
  }

  @EventHandler
  public void drag(InventoryDragEvent e) {
    if (e.getView().getTopInventory().getHolder() instanceof Page) e.setCancelled(true);
  }

  @EventHandler
  public void quit(PlayerQuitEvent e) {
    dismiss(e.getPlayer().getUniqueId());
  }

  void ask(Page m, String question, Consumer<String> apply, Runnable back) {
    m.p.closeInventory();
    if (a.session(m.p.getUniqueId()).dock) {
      display(
          m,
          new Prompt(System.currentTimeMillis() + 120000, m.admin, apply, back),
          Wire.request("MENU_INPUT", clean(question)));
      return;
    }
    prompts.put(
        m.p.getUniqueId(), new Prompt(System.currentTimeMillis() + 90000, m.admin, apply, back));
    m.p.sendMessage("§b◆ " + question + "§7 · Введите в чат. Для отмены — §fотмена");
  }

  @EventHandler(priority = EventPriority.LOWEST)
  public void chat(AsyncPlayerChatEvent e) {
    Player p = e.getPlayer();
    var q = prompts.remove(p.getUniqueId());
    if (q == null) return;
    e.setCancelled(true);
    String text = e.getMessage().strip();
    a.main(
        () ->
            exec(
                p,
                q.admin,
                () -> {
                  if (q.until > System.currentTimeMillis()
                      && !text.equalsIgnoreCase("отмена")
                      && !text.equalsIgnoreCase("cancel")) q.input.accept(text);
                  if (!(p.getOpenInventory().getTopInventory().getHolder() instanceof Page))
                    q.back.run();
                }));
  }

  boolean route(Player p, boolean personal, String[] args) {
    String op = args.length == 0 ? "" : args[0];
    if (op.equals("menu") || args.length == 0) {
      prompts.remove(p.getUniqueId());
      home(p);
      return true;
    }
    if (op.equals("admin") && args.length >= 2 && args[1].equalsIgnoreCase("players")) {
      require(args.length <= 3);
      directory.open(p, args.length == 3 ? args[2] : "");
      return true;
    }
    if (personal) {
      switch (op) {
        case "help" -> p.sendMessage(a.usage(true, args));
        case "mine", "manage" -> owned(p, 0);
        case "map", "list" ->
            directory(p, args.length > 1 ? Integer.parseInt(args[1]) : 0, "", false);
        case "find" ->
            directory(
                p,
                0,
                args.length > 1 ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)) : "",
                false);
        case "residents", "team" -> directory(p, 0, "", true);
        case "status" -> progressCard(p);
        case "border" -> a.border(p);
        case "admin" -> admin(p);
        case "atlas", "projects" -> openAtlas(p, op);
        case "info" -> {
          var island = args.length == 1 ? a.journey.own(p.getUniqueId()) : a.island(args[1]);
          if (island == null) throw new IllegalStateException("NO_ISLAND");
          card(p, island, () -> home(p));
        }
        case "add", "remove" -> {
          if (args.length != 2) throw new IllegalArgumentException();
          var island = a.journey.own(p.getUniqueId());
          if (island == null) throw new IllegalStateException("NO_ISLAND");
          a.member(p, island, a.target(args[1]), op.equals("add") ? "MEMBER" : "VISITOR");
          p.sendMessage("§a✓ " + summary(island));
        }
        case "travel", "firsttp" -> {
          if (args.length == 2 && args[1].equalsIgnoreCase("confirm")) return false;
          if (args.length != 1) throw new IllegalArgumentException();
          travel(p);
        }
        default -> {
          return false;
        }
      }
      return true;
    }
    if (op.equals("map")
        || op.equals("islands") && (args.length == 1 || args[1].matches("[0-9]+"))) {
      directory(p, args.length == 1 ? 0 : Integer.parseInt(args[1]), "", false);
      return true;
    }
    if (op.equals("admin") && (args.length == 1 || args[1].equals("menu"))) {
      prompts.remove(p.getUniqueId());
      admin(p);
      return true;
    }
    if (op.equals("zone")) {
      perm(p, ADMIN);
      zones(p);
      return true;
    }
    return false;
  }

  void confirm(Page from, String text, Runnable ok, Runnable back) {
    Page q = new Page(from.p, from.admin, "Подтверждение", back);
    q.layout = "confirm";
    q.put(
        21,
        Material.LIME_CONCRETE,
        "§aПодтвердить",
        () -> {
          from.p.closeInventory();
          ok.run();
        },
        text);
    q.put(23, Material.RED_CONCRETE, "§cОтмена", back);
    q.show();
  }

  void cmd(Player p, String command) {
    p.closeInventory();
    p.performCommand(command);
  }

  String nick(UUID u) {
    var user = Bukkit.getPlayer(u);
    return user == null ? a.db.names.getOrDefault(u, u.toString().substring(0, 8)) : user.getName();
  }

  void travel(Player p) {
    String reason = a.journey.blocked(p);
    if (!reason.isBlank()) throw new IllegalStateException(reason);
    var m = new Page(p, false, "Первое путешествие", () -> home(p));
    a.journey.confirm.put(p.getUniqueId(), System.currentTimeMillis() + 30000);
    confirm(
        m,
        "Разовый перенос · " + a.journey.own(p.getUniqueId()).name,
        () -> {
          a.journey.confirm.put(p.getUniqueId(), System.currentTimeMillis() + 30000);
          a.journey.begin(p, true);
        },
        () -> {
          a.journey.confirm.remove(p.getUniqueId());
          home(p);
        });
  }

  String summary(Island i) {
    return "§b"
        + i.name
        + " §7· "
        + (i.starter() ? "Центр" : "Создатель §f" + nick(i.owner))
        + " §7· "
        + i.survey.area()
        + " м² · "
        + i.survey.sx()
        + " "
        + i.survey.sz()
        + (i.residents().isEmpty() ? "" : " · Сожители §f" + a.residents(i));
  }

  void openAtlas(Player p, String screen) {
    if (!a.session(p.getUniqueId()).atlas) throw new IllegalStateException("NEED_FABRIC");
    p.closeInventory();
    a.send(p, arch.Wire.request("OPEN_SCREEN", screen));
  }

  void progressCard(Player p) {
    var m = new Page(p, false, "Мой прогресс", () -> home(p));
    UUID id = p.getUniqueId();
    var allowed = a.imports.sizes(p);
    m.head(
        13,
        id,
        p.getName(),
        null,
        "Активно · " + a.db.player(id).seconds / 60 + " мин",
        "Доступны размеры · " + allowed,
        "Следующее заселение · "
            + (a.claims.rights(p).time() || a.claims.next(id) <= System.currentTimeMillis()
                ? "сейчас"
                : stamp(a.claims.next(id))));
    m.put(
        21,
        Material.BOOK,
        "Мои заявки",
        () -> lines(p, false, "Мои заявки", a.requests(p, false), 0, () -> progressCard(p)));
    m.put(23, Material.COMPASS, "Мои острова", () -> owned(p, 0));
    m.put(
        31,
        Material.CLOCK,
        "Очередь",
        () ->
            lines(
                p,
                false,
                "Очередь",
                a.handle(p, a.session(id), arch.Wire.request("JOB_STATUS")),
                0,
                () -> progressCard(p)));
    m.show();
  }

  void lines(
      Player p, boolean restricted, String name, List<String> lines, int page, Runnable back) {
    var m = new Page(p, restricted, name, back);
    if (lines.isEmpty()) m.item(22, Material.PAPER, "Записей пока нет");
    for (int j = 0; j < 28 && page * 28 + j < lines.size(); j++) {
      String line = lines.get(page * 28 + j);
      var text = new ArrayList<String>();
      for (int start = 0; start < line.length(); start += 42)
        text.add(line.substring(start, Math.min(start + 42, line.length())));
      m.item(
          SLOTS[j],
          Material.PAPER,
          "§b" + (page * 28 + j + 1) + " · " + name,
          text.toArray(String[]::new));
    }
    m.pages(page, lines.size(), k -> lines(p, restricted, name, lines, k, back));
    m.show();
  }

  void directory(Player p, int page, String query, boolean shared) {
    if (page < 0 || page > 4096) throw new IllegalArgumentException();
    var m = new Page(p, false, shared ? "Я живу здесь" : "Карта островов", () -> home(p));
    var all =
        a.ocean.all.values().stream()
            .filter(
                i ->
                    i.published()
                        && a.visible(i, p)
                        && a.matches(i, p, query)
                        && (!shared || i.resident(p.getUniqueId())))
            .sorted(Comparator.comparingInt(i -> i.starter() ? 0 : 1))
            .toList();
    Runnable back = () -> directory(p, page, query, shared);
    m.put(
        4,
        Material.SPYGLASS,
        "Поиск по названию или нику",
        () ->
            ask(
                m,
                "Название, ник создателя или сожителя",
                s -> directory(p, 0, s, shared),
                () -> {
                  if (p.getOpenInventory().getTopInventory().getHolder() instanceof Page) return;
                  back.run();
                }),
        query);
    if (!query.isBlank())
      m.put(46, Material.PAPER, "Сбросить поиск", () -> directory(p, 0, "", shared));
    if (all.isEmpty()) m.item(22, Material.MAP, "Островов пока нет");
    for (int j = 0; j < 28 && page * 28 + j < all.size(); j++) {
      var i = all.get(page * 28 + j);
      m.put(
          SLOTS[j],
          i.starter() ? Material.BELL : Material.valueOf(i.flag),
          "§b" + i.name,
          () -> card(p, i, back),
          i.starter() ? "§6Центральный остров" : "Создатель · " + nick(i.owner),
          "Сожители · " + i.residents().size(),
          "Суша · " + i.survey.area() + " м²",
          "X " + i.survey.sx() + "   Z " + i.survey.sz());
    }
    m.pages(page, all.size(), k -> directory(p, k, query, shared));
    if (a.session(p.getUniqueId()).atlas)
      m.put(53, Material.FILLED_MAP, "Открыть карту Fabric", () -> openAtlas(p, "map"));
    m.show();
  }

  void card(Player p, Island i, Runnable back) {
    require(i.published() && a.visible(i, p));
    var m = new Page(p, false, i.name, back);
    if (!i.starter()) m.head(13, i.owner, "§6Создатель · " + nick(i.owner), null, i.motto);
    else m.item(13, Material.BELL, "§6Центральный остров");
    m.put(
        20,
        Material.FILLED_MAP,
        "§b" + i.name,
        () -> {
          p.closeInventory();
          p.sendMessage(summary(i));
        },
        "Суша · " + i.survey.area() + " м²",
        "Высота · " + i.survey.minY() + " – " + i.survey.maxY(),
        "X " + i.survey.sx() + "   Z " + i.survey.sz(),
        i.description);
    m.put(
        22,
        Material.PLAYER_HEAD,
        "Сожители · " + i.residents().size(),
        () -> roster(p, i, 0, back),
        "Показать игроков");
    if (i.owner.equals(p.getUniqueId()) || i.role(p.getUniqueId()).equals("ADMIN"))
      m.put(24, Material.REPEATER, "Управлять", () -> island(p, i));
    if (i.resident(p.getUniqueId()))
      m.put(
          33,
          Material.OAK_DOOR,
          "Съехать",
          () ->
              confirm(
                  m,
                  "Выйти из команды",
                  () -> {
                    if (i.resident(p.getUniqueId())) {
                      i.members.remove(p.getUniqueId());
                      a.db.members(i, p.getUniqueId(), "VISITOR");
                      a.invalidate();
                    }
                    home(p);
                  },
                  back));
    if (i.can(p.getUniqueId(), "visit") || i.starter())
      m.put(
          31,
          Material.COMPASS,
          "Курс к острову",
          () -> {
            require(a.visible(i, p) && p.getWorld() == a.world());
            p.closeInventory();
            p.setCompassTarget(
                new Location(a.world(), i.survey.sx(), i.survey.sy(), i.survey.sz()));
            p.sendMessage(summary(i));
          });
    m.show();
  }

  void roster(Player p, Island i, int n, Runnable back) {
    require(a.visible(i, p));
    var m = new Page(p, false, "Сожители", () -> card(p, i, back));
    var ids = i.residents();
    if (ids.isEmpty()) m.item(22, Material.PAPER, "Пока нет сожителей");
    for (int j = 0; j < 28 && n * 28 + j < ids.size(); j++) {
      var u = ids.get(n * 28 + j);
      m.head(SLOTS[j], u, nick(u), null, role(i.role(u)));
    }
    m.pages(n, ids.size(), k -> roster(p, i, k, back));
    m.show();
  }

  void home(Player p) {
    UUID u = p.getUniqueId();
    var m = new Page(p, false, "Моя гавань", null);
    long minutes = a.db.player(u).seconds / 60;
    m.head(
        13,
        u,
        "§b" + p.getName(),
        null,
        "Активная игра §f" + minutes / 60 + " ч " + minutes % 60 + " мин",
        a.commons.builder(p)
            ? "§aСтроительство на спавне доступно"
            : "§eСпавн откроется после " + a.commons.hours() + " ч");
    m.put(
        20,
        Material.GRASS_BLOCK,
        "§aПолучить остров",
        () ->
            confirm(
                m,
                "Создание острова · раз в полгода",
                () -> cmd(p, "island create"),
                () -> home(p)),
        a.natural() ? "Первый свободный по очереди" : "Случайный · 150 × 150",
        "Действует лимит в полгода");
    m.put(22, Material.MAP, "§bМои острова", () -> owned(p, 0), "Жители, права и стиль");
    m.put(
        24,
        Material.OAK_BOAT,
        "§6Первое путешествие",
        () ->
            confirm(
                m,
                "Одноразовый перенос из порта",
                () -> {
                  a.journey.confirm.put(u, System.currentTimeMillis() + 30000);
                  a.journey.begin(p, true);
                },
                () -> home(p)),
        "Один перенос из порта",
        "Стойте неподвижно.");
    m.put(
        30,
        Material.COMPASS,
        "Навигация",
        () -> cmd(p, "island track"),
        "Показать или скрыть курс");
    m.put(
        32,
        Material.CHEST,
        "§eПомощь новичкам",
        () -> {
          var id = p.getUniqueId();
          if (!a.commons.showing.add(id)) a.commons.showing.remove(id);
          p.closeInventory();
          p.sendMessage(
              "§bГраницы общих зон · " + (a.commons.showing.contains(id) ? "видны" : "скрыты"));
        },
        "Сундуки и урожай",
        "Показать или скрыть границы рядом");
    m.put(
        40,
        Material.WRITABLE_BOOK,
        "Карта островов",
        () -> directory(p, 0, "", false),
        "Поиск по названию и нику");
    m.put(11, Material.EXPERIENCE_BOTTLE, "Мой прогресс", () -> progressCard(p));
    m.put(
        15,
        Material.PLAYER_HEAD,
        "Я живу здесь",
        () -> directory(p, 0, "", true),
        "Острова, где вы сожитель");
    if (a.session(u).atlas) {
      m.put(
          38,
          Material.CARTOGRAPHY_TABLE,
          "§aМастерская Fabric",
          () -> openAtlas(p, "atlas"),
          "Выбор острова по карте");
      m.put(42, Material.BOOK, "Мои проекты", () -> openAtlas(p, "projects"));
    } else
      m.put(
          38,
          Material.SPRUCE_SAPLING,
          "Случайный остров",
          () ->
              confirm(
                  m, "Получить случайный остров", () -> cmd(p, "island random"), () -> home(p)));
    if (p.hasPermission("archipelago." + ADMIN)) {
      m.layout = "home";
      m.put(53, Material.NETHER_STAR, "§6Управление сервером", () -> admin(p));
      m.put(
          51,
          Material.PLAYER_HEAD,
          "Игроки",
          () -> directory.open(p, ""),
          "Стройка без ожидания и личные права");
    }
    m.show();
  }

  void owned(Player p, int n) {
    var m = new Page(p, false, "Мои острова", () -> home(p));
    var list =
        a.ocean.all.values().stream()
            .filter(
                i ->
                    i.published()
                        && !i.starter()
                        && Set.of("OWNER", "ADMIN").contains(i.role(p.getUniqueId())))
            .toList();
    if (list.isEmpty())
      m.put(22, Material.PAPER, "Пока нет своих островов", () -> home(p), "Вернуться к заселению");
    for (int j = 0; j < 28 && 28 * n + j < list.size(); j++) {
      Island i = list.get(28 * n + j);
      m.put(
          SLOTS[j],
          Material.valueOf(i.flag),
          "§b" + i.name,
          () -> island(p, i),
          i.survey.area() + " м² · " + nick(i.owner),
          "Изменить настройки");
    }
    m.pages(n, list.size(), k -> owned(p, k));
    m.show();
  }

  void island(Player p, Island i) {
    require(
        i.published()
            && !i.starter()
            && Set.of("ADMIN", "OWNER").contains(i.role(p.getUniqueId())));
    var m = new Page(p, false, "Управление островом", () -> owned(p, 0));
    Runnable back = () -> island(p, i);
    m.head(4, i.owner, "§b" + i.name, null, "Владелец · " + nick(i.owner));
    m.put(
        11,
        Material.NAME_TAG,
        "Название",
        () -> ask(m, "Новое имя", s -> a.update(p, i, "rename", s), back),
        i.name);
    m.put(13, Material.PLAYER_HEAD, "Команда", () -> people(p, i, 0), "Роли, доступ и блокировка");
    if (i.owner.equals(p.getUniqueId()))
      m.put(
          15,
          Material.IRON_DOOR,
          "Доступ",
          () -> {
            a.update(
                p,
                i,
                "privacy",
                switch (i.privacy) {
                  case "PUBLIC" -> "HIDDEN";
                  case "HIDDEN" -> "CLOSED";
                  default -> "PUBLIC";
                });
            back.run();
          },
          switch (i.privacy) {
            case "PUBLIC" -> "§aОткрыт";
            case "HIDDEN" -> "§eСкрыт";
            default -> "§cЗакрыт";
          },
          "Нажмите для переключения");
    String[] names = {"PvP", "Взрывы", "Огонь", "Урон от мобов"};
    String[] keys = {"pvp", "explosions", "fireSpread", "mobGriefing"};
    for (int j = 0; j < keys.length; j++) {
      String k = keys[j];
      m.toggle(
          19 + j * 2,
          names[j],
          i.options.contains(k),
          () -> {
            a.update(p, i, "option", k);
            back.run();
          },
          "Разрешить или запретить");
    }
    m.put(
        29,
        Material.WRITABLE_BOOK,
        "Описание",
        () ->
            ask(
                m,
                "До 160 знаков. Минус очищает описание",
                s -> a.update(p, i, "description", s),
                back),
        "Публикуется после проверки");
    m.put(
        31,
        Material.PAPER,
        "Девиз",
        () -> ask(m, "Девиз до 60 знаков", s -> a.update(p, i, "motto", s), back),
        i.motto);
    m.put(
        33,
        Material.CYAN_BANNER,
        "Значок из руки",
        () -> {
          a.update(p, i, "flag", p.getInventory().getItemInMainHand().getType().name());
          back.run();
        },
        "Возьмите предмет перед открытием");
    m.put(
        39,
        Material.PAINTING,
        "Цвет",
        () -> ask(m, "Цвет в формате 27B5B1", s -> a.update(p, i, "color", s), back),
        "#" + i.color);
    m.put(
        41,
        Material.SPYGLASS,
        "Граница",
        () -> cmd(p, "arch border"),
        "Показать границу под ногами");
    m.show();
  }

  void people(Player p, Island i, int n) {
    Page m = new Page(p, false, "Команда острова", () -> island(p, i));
    m.put(
        4,
        Material.NAME_TAG,
        "Добавить сожителя по нику",
        () ->
            ask(
                m,
                "Ник игрока, который уже заходил на сервер",
                text -> a.member(p, i, a.target(text), "MEMBER"),
                () -> people(p, i, 0)));
    var users = new LinkedHashSet<>(i.members.keySet());
    Bukkit.getOnlinePlayers().forEach(q -> users.add(q.getUniqueId()));
    users.addAll(a.db.names.keySet());
    users.remove(i.owner);
    var ids = List.copyOf(users);
    for (int j = 0; j < 28 && 28 * n + j < ids.size(); j++) {
      UUID u = ids.get(n * 28 + j);
      m.head(SLOTS[j], u, "§b" + nick(u), () -> roles(p, i, u), role(i.role(u)), "Настроить права");
    }
    m.pages(n, ids.size(), k -> people(p, i, k));
    m.show();
  }

  String role(String key) {
    return switch (key) {
      case "ADMIN" -> "Управляющий";
      case "BANNED" -> "Заблокирован";
      case "MEMBER" -> "Участник";
      default -> "Гость";
    };
  }

  void roles(Player p, Island i, UUID u) {
    var m = new Page(p, false, "Права игрока", () -> people(p, i, 0));
    m.head(4, u, nick(u), null, role(i.role(u)));
    int slot = 10;
    for (String r : List.of("VISITOR", "MEMBER", "ADMIN", "BANNED")) {
      m.toggle(
          slot,
          role(r),
          i.role(u).equals(r),
          () -> {
            a.member(p, i, u, r);
            people(p, i, 0);
          },
          "Применить стандартные права");
      slot += 2;
    }
    var labels =
        List.of(
            "Ломать",
            "Строить",
            "Сундуки",
            "Механизмы",
            "Существа",
            "Транспорт",
            "Рыбалка",
            "Посещение",
            "Берег");
    var keys =
        List.of(
            "break",
            "place",
            "containers",
            "switches",
            "entities",
            "transport",
            "fishing",
            "visit",
            "waterBuild");
    if (!Set.of("ADMIN", "BANNED").contains(i.role(u)))
      for (int j = 0; j < keys.size(); j++) {
        String k = keys.get(j);
        m.toggle(
            SLOTS[j + 7],
            labels.get(j),
            i.can(u, k),
            () -> {
              var enabled = new ArrayList<>(keys.stream().filter(t -> i.can(u, t)).toList());
              if (!enabled.remove(k)) enabled.add(k);
              a.member(
                  p, i, u, enabled.isEmpty() ? "BANNED" : "MEMBER:" + String.join(":", enabled));
              people(p, i, 0);
            },
            "Точные права участника",
            "Без разрешений — блокировка");
      }
    m.show();
  }

  void admin(Player p) {
    var m = new Page(p, true, "Управление сервером", () -> home(p));
    m.put(
        10, Material.PLAYER_HEAD, "Игроки", () -> directory.open(p, ""), "Стройка и личные права");
    m.put(
        12,
        Material.BELL,
        "Стартовый остров",
        () -> starterSettings(p),
        "Защита, общие зоны и порт");
    m.put(14, Material.FILLED_MAP, "Острова", () -> islandSettings(p), "Владельцы и генерация");
    m.put(16, Material.WRITABLE_BOOK, "Заявки", () -> moderate(p, 0), "Размеры и описания");
    m.put(
        20,
        Material.OAK_BOAT,
        "Первое путешествие",
        () -> flags(p, false),
        "Перенос, лодка и навигация");
    m.put(22, Material.REPEATER, "Сервер", () -> system(p), "Лимиты, миры и журнал");
    m.show();
  }

  void starterSettings(Player p) {
    var m = new Page(p, true, "Стартовый остров", () -> admin(p));
    m.put(
        10,
        Material.PLAYER_HEAD,
        "Доступ игрокам",
        () -> directory.open(p, ""),
        "Без ожидания · " + a.commons.hours() + " ч");
    m.put(
        12, Material.SHIELD, "Права для всех", () -> flags(p, true), "Что разрешено по умолчанию");
    m.put(14, Material.BELL, "Порт и стройка", () -> spawn(p), "Точка входа и часы до стройки");
    m.put(16, Material.GOLDEN_AXE, "Общие зоны", () -> zones(p), "Сундуки и сбор урожая");
    m.show();
  }

  void islandSettings(Player p) {
    var m = new Page(p, true, "Острова", () -> admin(p));
    m.put(10, Material.FILLED_MAP, "Все острова", () -> registry(p, 0), "Найти остров и владельца");
    m.put(12, Material.GRASS_BLOCK, "Генерация", () -> generation(p), "Размеры, зазоры и поиск");
    m.put(14, Material.CLOCK, "Очередь и отмена", () -> queue(p), "Проверить активные задания");
    m.show();
  }

  void system(Player p) {
    var m = new Page(p, true, "Сервер", () -> admin(p));
    m.put(10, Material.CLOCK, "Общие лимиты", () -> progress(p), "Размеры, время и AFK");
    m.put(12, Material.ENDER_EYE, "Правила миров", () -> rules(p), "Ад, Энд и защита чата");
    m.put(
        14,
        Material.RECOVERY_COMPASS,
        "Журнал действий",
        () -> lines(p, true, "Журнал", a.admin(p, new String[] {"audit"}), 0, () -> system(p)),
        "Последние изменения");
    m.put(
        16,
        Material.REPEATER,
        "Перечитать настройки",
        () -> cmd(p, "arch admin reload"),
        "Загрузить конфигурацию с диска");
    m.show();
  }

  void queue(Player p) {
    perm(p, "admin.queue");
    var m = new Page(p, true, "Очередь", () -> islandSettings(p));
    var job = a.claims.active;
    m.put(
        13,
        Material.CLOCK,
        "Обновить",
        () -> queue(p),
        a.discovery.status(),
        a.imports.busy() ? "Готовим остров" : "Нет переноса");
    if (job != null)
      m.put(
          22,
          Material.BARRIER,
          nick(job.uid),
          () ->
              confirm(
                  m,
                  "Отменить заселение",
                  () -> a.admin(p, new String[] {"cancel", job.id.toString()}),
                  () -> queue(p)),
          job.commit ? "Идёт запись" : "Нажмите для отмены");
    m.put(31, Material.REDSTONE, "Остановить поиск", () -> cmd(p, "arch islands scan stop"));
    m.show();
  }

  void registry(Player p, int n) {
    var m = new Page(p, true, "Все острова", () -> islandSettings(p));
    var rows = List.copyOf(a.ocean.all.values());
    for (int j = 0; j < 28 && n * 28 + j < rows.size(); j++) {
      var i = rows.get(n * 28 + j);
      m.put(
          SLOTS[j],
          Material.valueOf(i.flag),
          i.name,
          () -> manage(p, i, n),
          i.state,
          i.owner.equals(Ocean.SYSTEM) ? "Сервер" : nick(i.owner),
          "X " + i.survey.sx() + "   Z " + i.survey.sz());
    }
    m.pages(n, rows.size(), k -> registry(p, k));
    m.show();
  }

  void manage(Player p, Island i, int n) {
    Runnable back = () -> registry(p, n);
    var m = new Page(p, true, i.name, back);
    m.put(10, Material.ENDER_PEARL, "Телепорт", () -> cmd(p, "arch admin island teleport " + i.id));
    if (i.published()) m.put(12, Material.MAP, "Карточка острова", () -> card(p, i, back));
    if (i.free()) {
      m.put(
          14,
          Material.BELL,
          "Назначить центральным",
          () -> confirm(m, "Сменить центр колец", () -> cmd(p, "arch starter set " + i.id), back));
      m.put(
          16,
          Material.PLAYER_HEAD,
          "Выдать игроку",
          () ->
              ask(
                  m,
                  "Ник получателя",
                  s -> a.admin(p, new String[] {"create", s, i.id.toString()}),
                  back));
      m.put(20, Material.SPYGLASS, "Переобследовать", () -> cmd(p, "arch islands rescan " + i.id));
    }
    if (i.state.equals("RETIRED"))
      m.put(
          22,
          Material.BARRIER,
          "Снять старую защиту",
          () ->
              confirm(
                  m,
                  "Освободить остров",
                  () -> cmd(p, "arch starter release " + i.id + " confirm"),
                  back));
    if (i.free() || i.state.equals("STARTER"))
      m.put(
          24,
          Material.NAME_TAG,
          "Переименовать",
          () ->
              ask(
                  m,
                  "Название",
                  s ->
                      a.journey.command(
                          p, false, new String[] {"islands", "name", i.id.toString(), s}),
                  back));
    m.show();
  }

  void config(Player p, String path, Object value) {
    perm(p, ADMIN);
    a.getConfig().set(path, value);
    a.saveConfig();
    a.config();
    a.db.log("MENU " + p.getUniqueId() + " " + path + " " + value);
  }

  void number(
      Page m, int k, String title, String path, int low, int high, int step, Runnable back) {
    int v = a.getConfig().getInt(path);
    m.item(
        k,
        Material.CLOCK,
        "§b" + title + " · §f" + v,
        "ЛКМ +" + step + "  §8/  §7ПКМ −" + step,
        "Пределы " + low + " … " + high);
    m.both(
        k,
        right -> {
          config(
              m.p,
              path,
              Math.clamp((long) a.getConfig().getInt(path) + (right ? -step : step), low, high));
          back.run();
        });
  }

  void setting(Page m, int k, String title, String key, Runnable back) {
    boolean v = a.getConfig().getBoolean(key);
    m.toggle(
        k,
        title,
        v,
        () -> {
          config(m.p, key, !v);
          back.run();
        },
        v ? "§aРазрешено" : "§7Выключено",
        "Нажмите для переключения");
  }

  void spawn(Player p) {
    var m = new Page(p, true, "Порт и стройка", () -> starterSettings(p));
    Runnable back = () -> spawn(p);
    number(m, 10, "Часы до строительства", "starter-island.build-hours", 0, 100000, 1, back);
    setting(m, 19, "Стартовый остров", "starter-island.enabled", back);
    setting(m, 12, "Вход на спавне", "starter-island.teleport-on-first-join", back);
    m.put(
        14,
        Material.COMPASS,
        "Точка входа",
        () ->
            confirm(m, "Использовать текущий блок", () -> cmd(p, "arch starter spawn set"), back));
    m.put(
        16,
        Material.OAK_BOAT,
        "Место отправления",
        () -> confirm(m, "Порт на текущем блоке", () -> cmd(p, "arch starter harbor set"), back));
    m.put(
        21,
        Material.BELL,
        "Назначить остров",
        () -> confirm(m, "Сделать этот остров стартовым", () -> cmd(p, "arch starter set"), back),
        "Встаньте на свободный остров");
    m.put(23, Material.ENDER_PEARL, "В порт", () -> cmd(p, "arch starter tp"));
    m.put(
        31,
        Material.BARRIER,
        "Снять назначение",
        () ->
            confirm(
                m,
                "Защита старого острова останется",
                () -> cmd(p, "arch starter clear confirm"),
                back));
    m.show();
  }

  void flags(Player p, boolean lobby) {
    var m =
        new Page(
            p,
            true,
            lobby ? "Права всех на спавне" : "Первое путешествие",
            () -> {
              if (lobby) starterSettings(p);
              else admin(p);
            });
    Runnable back = () -> flags(p, lobby);
    var keys = new ArrayList<>(lobby ? Harbour.PROTECTION : Harbour.SETTINGS);
    if (!lobby)
      keys.addAll(
          List.of("one-time-teleport.cancel-on-movement", "one-time-teleport.cancel-on-damage"));
    String[] names =
        lobby
            ? new String[] {
              "PvP",
              "Ломать всем до срока",
              "Строить всем до срока",
              "Взрывы",
              "Распространение огня",
              "Враждебные мобы",
              "Рыбалка",
              "Лодки",
              "Все контейнеры",
              "Переключатели",
              "Существа"
            }
            : new String[] {
              "Путешествие",
              "Разовый перенос",
              "Только с острова",
              "Учесть прибытие пешком",
              "Лодка",
              "Навигация",
              "Компас",
              "Индикатор Fabric",
              "Расстояние",
              "Отмена при движении",
              "Отмена при уроне"
            };
    for (int j = 0; j < names.length; j++)
      setting(
          m,
          SLOTS[j],
          names[j],
          (lobby ? "starter-island.protection." : "first-journey.") + keys.get(j),
          back);
    if (!lobby)
      number(
          m,
          40,
          "Отсчёт, сек",
          "first-journey.one-time-teleport.countdown-seconds",
          1,
          60,
          1,
          back);
    m.show();
  }

  void generation(Player p) {
    var m = new Page(p, true, "Острова и океан", () -> islandSettings(p));
    Runnable back = () -> generation(p);
    setting(m, 10, "Создание новых островов", "transfer.enabled", back);
    number(m, 12, "Колец на поиск", "transfer.attempts", 1, 80, 1, back);
    setting(m, 14, "Заселение природных островов", "transfer.natural-claims", back);
    number(m, 16, "Зазор между участками", "transfer.ring-clearance", 640, 2048, 32, back);
    number(m, 19, "Бюджет тика, мс", "generation.tick-budget-ms", 1, 20, 1, back);
    number(m, 21, "Радиус поиска", "scan.max-radius", 1, 63, 1, back);
    number(m, 23, "Мин. площадь", "scan.min-area", 16, 50000, 16, back);
    number(m, 25, "Бюджет, МиБ", "scan.disk-mib", 128, 4096, 32, back);
    number(m, 28, "Чанков за тик", "scan.overworld-per-tick", 1, 6, 1, back);
    m.item(30, Material.WATER_BUCKET, "Защита берега · 300 блоков", "От линии суши во все стороны");
    m.put(
        32,
        Material.FILLED_MAP,
        "Поиск здесь",
        () ->
            cmd(
                p,
                "arch islands scan overworld "
                    + Math.min(10, a.getConfig().getInt("scan.max-radius"))));
    m.put(34, Material.SPYGLASS, "Стартовые районы", () -> cmd(p, "arch islands prepare"));
    m.put(38, Material.BARRIER, "Остановить поиск", () -> cmd(p, "arch islands scan stop"));
    m.put(
        40,
        Material.COMPASS,
        "Статистика",
        () -> cmd(p, "arch islands stats"),
        a.imports.busy() || a.landing.busy() ? "Идёт перенос" : "Очередь свободна");
    m.put(42, Material.ENDER_EYE, "Проверить мир", () -> cmd(p, "arch worldgen verify"));
    m.show();
  }

  void progress(Player p) {
    var m = new Page(p, true, "Общие лимиты", () -> system(p));
    Runnable back = () -> progress(p);
    number(m, 10, "300 блоков, ч", "progression.300", 1, a.large - 1, 1, back);
    number(m, 12, "500 блоков, ч", "progression.500", a.medium + 1, 100000, 1, back);
    number(m, 14, "Порог AFK, сек", "players.afk-timeout-seconds", 15, 900, 15, back);
    number(m, 16, "Стройка, ч", "starter-island.build-hours", 0, 100000, 1, back);
    setting(m, 21, "OP без лимита размера", "administration.op-bypass-size-limit", back);
    setting(m, 23, "OP без ожидания", "administration.op-bypass-cooldown", back);
    m.put(31, Material.PLAYER_HEAD, "Настройки игрока", () -> directory.open(p, ""));
    m.show();
  }

  void rules(Player p) {
    var m = new Page(p, true, "Миры и журнал", () -> system(p));
    int slot = 10;
    for (String[] r :
        new String[][] {
          {"HavenRules", "nether-roof", "Запрет стройки над Адом"},
          {"HavenRules", "end-wings", "Запрет элитр в Энде"},
          {"TideWatch", "audit", "Журнал блоков"},
          {"TideWatch", "antispam", "Защита от спама"}
        }) {
      var plugin = Bukkit.getPluginManager().getPlugin(r[0]);
      if (plugin != null && plugin.isEnabled()) {
        boolean v = plugin.getConfig().getBoolean(r[1], true);
        m.toggle(
            slot,
            r[2],
            v,
            () -> {
              plugin.getConfig().set(r[1], !v);
              plugin.saveConfig();
              a.db.log("RULE " + p.getUniqueId() + " " + r[1] + " " + !v);
              rules(p);
            },
            r[0]);
      } else m.item(slot, Material.BARRIER, r[0], "Не установлен");
      slot += 2;
    }
    m.put(
        31, Material.SPYGLASS, "Инспектор", () -> cmd(p, "watchblock"), "ПКМ по блоку для истории");
    m.show();
  }

  void moderate(Player p, int n) {
    perm(p, "admin.requests");
    var m = new Page(p, true, "Модерация", () -> admin(p));
    List<Consumer<Integer>> tasks = new ArrayList<>();
    for (var r : a.db.requests.values())
      if (r.status().equals("PENDING"))
        tasks.add(
            k -> {
              m.item(
                  k,
                  Material.WRITABLE_BOOK,
                  r.nick() + " · " + r.spec().size(),
                  r.reason(),
                  "ЛКМ принять · ПКМ отказать");
              m.both(
                  k,
                  right -> {
                    a.admin(
                        p, new String[] {"request", right ? "deny" : "approve", r.id().toString()});
                    p.closeInventory();
                  });
            });
    for (var e : a.db.pending.entrySet())
      tasks.add(
          k -> {
            m.item(k, Material.PAPER, "Описание", e.getValue(), "ЛКМ принять · ПКМ отказать");
            m.both(
                k,
                right -> {
                  a.admin(
                      p,
                      new String[] {
                        "description", e.getKey().toString(), right ? "deny" : "approve"
                      });
                  p.closeInventory();
                });
          });
    if (tasks.isEmpty()) m.item(22, Material.FEATHER, "Новых заявок нет");
    for (int j = 0; j < 28 && 28 * n + j < tasks.size(); j++)
      tasks.get(28 * n + j).accept(SLOTS[j]);
    m.pages(n, tasks.size(), k -> moderate(p, k));
    m.show();
  }

  void builders(Player p, int n) {
    var m = new Page(p, true, "Список строителей", () -> directory.open(p, ""));
    Runnable back = () -> builders(p, 0);
    var entries = new ArrayList<>(a.getConfig().getStringList(TRUST));
    m.put(
        4,
        Material.NAME_TAG,
        "§aДобавить по нику",
        () ->
            ask(
                m,
                "Ник игрока",
                text -> {
                  require(text.matches("[A-Za-z0-9_]{1,16}"));
                  var online = Bukkit.getPlayerExact(text);
                  String value = online == null ? text : online.getUniqueId().toString();
                  var current = new ArrayList<>(a.getConfig().getStringList(TRUST));
                  if (current.stream().noneMatch(value::equalsIgnoreCase)) current.add(value);
                  config(p, TRUST, current);
                },
                back),
        "Можно указать ещё не заходившего игрока");
    for (int j = 0; j < 28 && 28 * n + j < entries.size(); j++) {
      String entry = entries.get(n * 28 + j);
      Runnable remove =
          () ->
              confirm(
                  m,
                  "Закрыть досрочный доступ",
                  () -> {
                    var current = new ArrayList<>(a.getConfig().getStringList(TRUST));
                    current.remove(entry);
                    config(p, TRUST, current);
                    back.run();
                  },
                  back);
      if (entry.length() == 36) {
        UUID u = UUID.fromString(entry);
        m.head(SLOTS[j], u, nick(u), remove, "Убрать из списка");
      } else m.put(SLOTS[j], Material.NAME_TAG, entry, remove, "Убрать из списка");
    }
    m.pages(n, entries.size(), k -> builders(p, k));
    m.show();
  }

  void zones(Player p) {
    var m = new Page(p, true, "Общие зоны", () -> starterSettings(p));
    var c = a.commons;
    UUID id = p.getUniqueId();
    Runnable back = () -> zones(p);
    var points = c.drawing.get(id);
    m.put(
        10,
        Material.STICK,
        points == null ? "§aНачать разметку" : "Продолжить разметку",
        () -> {
          require(a.ocean.starter() != null);
          c.drawing.computeIfAbsent(id, k -> new ArrayList<>());
          p.closeInventory();
          p.sendMessage(
              "§bПалка §f· ПКМ по блоку — точка, ЛКМ — отменить точку. §b/arch zone §fдля"
                  + " сохранения.");
        },
        "Возьмите обычную палку",
        "ПКМ — вершина · ЛКМ — назад",
        "3–64 вершины · /arch zone");
    m.put(
        12,
        Material.FILLED_MAP,
        "Точка под ногами",
        () -> {
          c.drawing.computeIfAbsent(id, k -> new ArrayList<>());
          c.add(p, p.getLocation());
          back.run();
        },
        "Можно размечать без палки");
    m.put(
        14,
        Material.LIME_CONCRETE,
        "§aЗамкнуть и сохранить",
        () -> {
          c.store(p);
          back.run();
        },
        "Вершин · " + (points == null ? 0 : points.size()),
        "Контур не должен пересекать себя");
    m.put(
        16,
        Material.BARRIER,
        "Отменить разметку",
        () -> {
          c.drawing.remove(id);
          back.run();
        });
    m.put(
        47,
        Material.BARREL,
        "§6Стартовый набор",
        () -> {
          var target = p.getTargetBlockExact(5);
          require(target != null && c.share(target));
          confirm(
              m,
              "Наполнить пустой общий сундук",
              () -> {
                require(
                    c.share(target)
                        && target.getWorld() == p.getWorld()
                        && p.getLocation().distanceSquared(target.getLocation()) <= 49);
                var inv = ((org.bukkit.block.Container) target.getState()).getInventory();
                require(inv.isEmpty());
                for (int j = 0; j < 3; j++) {
                  inv.setItem(3 * j, new ItemStack(Material.OAK_BOAT));
                  inv.setItem(3 * j + 1, new ItemStack(Material.BREAD, 8));
                  inv.setItem(3 * j + 2, new ItemStack(Material.OAK_SAPLING, 3));
                }
                a.db.log("COMMONS KIT " + p.getUniqueId() + " " + target.getLocation());
                p.sendMessage("§b◆ В сундуке три набора.");
              },
              back);
        },
        "Смотрите на пустой сундук в зоне",
        "Три лодки, хлеб и саженцы",
        "Без автоматического пополнения");
    m.toggle(
        4,
        "Границы",
        c.showing.contains(id),
        () -> {
          if (!c.showing.add(id)) c.showing.remove(id);
          p.closeInventory();
        },
        "Показать частицы");
    int j = 0;
    for (Plot t : c.plots) {
      if (j >= 21) break;
      int k = j++;
      m.put(
          19 + (k % 7) + 9 * (k / 7),
          Material.CHEST,
          "Общая зона " + j,
          () ->
              confirm(
                  m,
                  "Удалить эту зону",
                  () -> {
                    c.plots.remove(t);
                    c.persist(p);
                    back.run();
                  },
                  back),
          "Вершин · " + t.points().size(),
          "Начало · " + t.points().getFirst().x() + " / " + t.points().getFirst().z(),
          "Нажмите для удаления");
    }
    m.show();
  }
}
