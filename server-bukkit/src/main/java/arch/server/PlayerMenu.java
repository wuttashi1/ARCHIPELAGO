package arch.server;

import static arch.server.Archipelago.*;
import static arch.server.StarterAccess.*;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;

/** UUID-bound actions live on the server. Each view retains its own search and return path. */
final class PlayerMenu {
  final DockMenu d;
  final Archipelago a;

  PlayerMenu(DockMenu menu) {
    d = menu;
    a = menu.a;
  }

  static final int[] SLOTS = {10, 14, 19, 23, 28, 32};

  record Entry(UUID id, String name, boolean online, boolean trusted) {}

  record Browse(String query, int filter, int page) {}

  static List<Entry> select(Collection<Entry> all, Browse b) {
    String q = b.query.toLowerCase(Locale.ROOT);
    return all.stream()
        .filter(
            e ->
                (b.filter == 0 || (b.filter == 1 ? e.online : e.trusted))
                    && e.name.toLowerCase(Locale.ROOT).contains(q))
        .sorted(
            Comparator.comparing(Entry::online)
                .reversed()
                .thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Entry::id))
        .toList();
  }

  void open(Player p, String query) {
    perm(p, DockMenu.ADMIN);
    require(query.matches("[a-zA-Z0-9_]{0,16}"));
    list(p, new Browse(query, 0, 0));
  }

  void list(Player p, Browse b) {
    var m = d.new Page(p, true, "Игроки", () -> d.admin(p));
    var known = new HashMap<>(a.db.names);
    Set<UUID> connected = new HashSet<>();
    for (var user : Bukkit.getOnlinePlayers()) {
      known.put(user.getUniqueId(), user.getName());
      connected.add(user.getUniqueId());
    }
    var all = new ArrayList<Entry>();
    known.forEach(
        (id, name) ->
            all.add(new Entry(id, name, connected.contains(id), a.commons.trusted(id, name))));
    var rows = select(all, b);
    int pages = Math.max(1, (rows.size() + 5) / 6), page = Math.clamp(b.page, 0, pages - 1);
    Browse state = new Browse(b.query, b.filter, page);
    Runnable back = () -> list(p, state);
    m.layout =
        "players|"
            + page
            + "|"
            + pages
            + "|"
            + b.filter
            + "|"
            + b.query
            + "|"
            + rows.size()
            + "|"
            + a.commons.hours();
    m.search =
        (q, tab) -> {
          require(q.matches("[a-zA-Z0-9_]{0,16}"));
          list(p, new Browse(q, tab == 4 ? b.filter : tab - 1, 0));
        };
    m.put(
        4,
        Material.SPYGLASS,
        b.query.isEmpty() ? "Поиск по нику" : "Поиск · " + b.query,
        () -> d.ask(m, "Ник или его часть", q -> m.search.accept(q, 4), back),
        "Можно ввести часть ника");
    if (!b.query.isEmpty())
      m.put(5, Material.BARRIER, "Сбросить поиск", () -> m.search.accept("", 4));
    for (int i = 0; i < 3; i++) {
      int f = i;
      m.put(
          1 + i,
          List.of(Material.BOOK, Material.EMERALD, Material.GOLDEN_AXE).get(i),
          (b.filter == i ? "§a✓ " : "") + List.of("Все", "В сети", "Без ожидания").get(i),
          () -> list(p, new Browse(b.query, f, 0)),
          "Фильтр по игрокам");
    }
    m.put(
        7,
        Material.NAME_TAG,
        "Добавить по нику",
        () -> d.builders(p, 0),
        "Список строителей и добавление до первого входа");
    if (page > 0)
      m.put(
          47,
          Material.ARROW,
          "Назад по списку",
          () -> list(p, new Browse(b.query, b.filter, page - 1)));
    if (page + 1 < pages)
      m.put(
          51,
          Material.ARROW,
          "Дальше по списку",
          () -> list(p, new Browse(b.query, b.filter, page + 1)));
    if (rows.isEmpty())
      m.item(22, Material.FEATHER, "Никого не найдено", "Смените фильтр или сбросьте поиск");
    for (int j = 0; j < 6 && page * 6 + j < rows.size(); j++) {
      var e = rows.get(page * 6 + j);
      int slot = SLOTS[j];
      long seconds = a.db.player(e.id).seconds;
      m.head(
          slot,
          e.id,
          e.name,
          () -> profile(p, e.id, back),
          (e.online ? "§aВ сети" : "§7Не в сети") + " · " + time(seconds),
          availability(seconds, e.trusted),
          "Открыть личные настройки");
      m.toggle(
          slot + 1,
          "Без ожидания",
          e.trusted,
          () -> change(p, e.id, "build", !e.trusted, back),
          e.name + " · Стройка на старте",
          "Пропустить " + a.commons.hours() + " ч",
          availability(seconds, e.trusted));
    }
    m.show();
  }

  String availability(long seconds, boolean trusted) {
    if (earned(seconds, a.commons.hours())) return "Стройка открыта по времени";
    if (trusted) return "Стройка открыта досрочно";
    return "До стройки · " + time(a.commons.hours() * 3600L - seconds + 59);
  }

  void change(Player p, UUID id, String key, boolean on, Runnable next) {
    perm(p, DockMenu.ADMIN);
    boolean all = key.equals("all");
    require(all || RIGHTS.contains(key));
    if (!key.equals("build")) perm(p, "admin.starter");
    var cfg = a.getConfig();
    String name = d.nick(id);
    if (all || key.equals("build")) {
      cfg.set(BUILDERS, builders(cfg.getStringList(BUILDERS), id, name, on));
    }
    if (!key.equals("build")) {
      var extras = new TreeSet<>(a.commons.extra.getOrDefault(id, Set.of()));
      if (all) {
        extras.clear();
        if (on) extras.addAll(RIGHTS.subList(1, RIGHTS.size()));
      } else if (on) extras.add(key);
      else extras.remove(key);
      cfg.set(EXTRA + "." + id, extras.isEmpty() ? null : new ArrayList<>(extras));
    }
    a.saveConfig();
    a.reloadConfig();
    a.commons.loadAccess();
    a.db.log("STARTER ACCESS " + p.getUniqueId() + " " + id + " " + key + " " + on);
    next.run();
  }

  void profile(Player p, UUID u, Runnable back) {
    String name = d.nick(u);
    var m = d.new Page(p, true, name, back);
    Runnable self = () -> profile(p, u, back);
    var progress = a.db.player(u);
    boolean trusted = a.commons.trusted(u, name);
    m.layout = "profile";
    m.head(
        10,
        u,
        name,
        null,
        (Bukkit.getPlayer(u) == null ? "Не в сети" : "В сети") + " · " + time(progress.seconds),
        u.toString());
    m.toggle(
        12,
        "Без ожидания",
        trusted,
        () -> change(p, u, "build", !trusted, self),
        "Стройка без " + a.commons.hours() + " ч",
        availability(progress.seconds, trusted));
    m.put(
        14, Material.BELL, "Стартовый остров", () -> spawn(p, u, self), "Стройка, сундуки и мобы");
    if (p.hasPermission("archipelago.admin.grant")) {
      m.put(
          16,
          Material.FILLED_MAP,
          "Размеры островов",
          () -> sizes(p, u, self),
          "По времени · до " + a.claims.limit(u) + " блоков",
          "Дополнительно · " + (progress.grants.isEmpty() ? "нет" : progress.grantText()));
    }
    if (p.hasPermission("archipelago.admin.grant") || p.hasPermission("archipelago.admin.travel")) {
      m.put(
          20,
          Material.CLOCK,
          "Время и заселение",
          () -> journey(p, u, self),
          "Часы, ожидание и перенос");
    }
    var own =
        a.ocean.all.values().stream().filter(i -> u.equals(i.owner) && i.published()).toList();
    if (own.isEmpty()) m.item(22, Material.OAK_BOAT, "Нет островов", "Владелец ещё не заселился");
    else
      m.put(
          22,
          Material.OAK_BOAT,
          "Острова · " + own.size(),
          () -> owned(p, u, 0, self),
          "Открыть карточки");
    m.show();
  }

  void owned(Player p, UUID u, int n, Runnable back) {
    var m = d.new Page(p, true, "Острова · " + d.nick(u), back);
    var own =
        a.ocean.all.values().stream().filter(i -> u.equals(i.owner) && i.published()).toList();
    for (int j = 0; j < 28 && n * 28 + j < own.size(); j++) {
      var i = own.get(n * 28 + j);
      m.put(
          DockMenu.SLOTS[j],
          Material.MAP,
          i.name,
          () -> d.card(p, i, () -> owned(p, u, n, back)),
          d.summary(i));
    }
    m.pages(n, own.size(), k -> owned(p, u, k, back));
    m.show();
  }

  void spawn(Player p, UUID u, Runnable back) {
    String name = d.nick(u);
    var m = d.new Page(p, true, "Спавн · " + name, back);
    Runnable self = () -> spawn(p, u, back);
    boolean build = a.commons.trusted(u, name);
    var extra = a.commons.extra.getOrDefault(u, Set.of());
    if (p.hasPermission("archipelago.admin.starter")) {
      boolean full = build && extra.size() == RIGHTS.size() - 1;
      m.toggle(
          10,
          "Все права на спавне",
          full,
          () ->
              d.confirm(
                  m,
                  name
                      + " · "
                      + (full
                          ? "Снять все личные права на старте?"
                          : "Открыть стройку, сундуки, существ, лодки и рыбалку?"),
                  () -> change(p, u, "all", !full, self),
                  self),
          full
              ? "Снять личные права"
              : "Выдано " + (extra.size() + (build ? 1 : 0)) + " из " + RIGHTS.size(),
          "Только на старте. Без OP и PvP.");
    }
    m.toggle(
        12,
        "Пропустить " + a.commons.hours() + " ч",
        build,
        () -> change(p, u, "build", !build, self),
        "Блоки и механизмы",
        availability(a.db.player(u).seconds, build));
    if (p.hasPermission("archipelago.admin.starter")) {
      for (int i = 1; i < RIGHTS.size(); i++) {
        var key = RIGHTS.get(i);
        boolean on = extra.contains(key);
        m.toggle(
            DockMenu.SLOTS[2 + i],
            List.of("Все контейнеры", "Существа и рамки", "Лодки", "Рыбалка").get(i - 1),
            on,
            () -> change(p, u, key, !on, self),
            a.journey.lobby(key)
                ? "Доступно всем"
                : List.of(
                        "Включая закрытые зоны",
                        "Включая урон животным",
                        "Посадка и управление",
                        "Использование удочки")
                    .get(i - 1),
            "Выключено — действуют общие правила");
      }
    }
    m.show();
  }

  void sizes(Player p, UUID u, Runnable back) {
    perm(p, "admin.grant");
    var m = d.new Page(p, true, "Размеры · " + d.nick(u), back);
    var pr = a.db.player(u);
    var online = Bukkit.getPlayer(u);
    for (int i = 0; i < arch.Spec.SIZES.size(); i++) {
      int size = arch.Spec.SIZES.get(i);
      boolean on = pr.grants.contains(size);
      boolean free =
          size <= a.claims.limit(u)
              || online != null
                  && (a.claims.rights(online).size()
                      || a.claims.rights(online).sizes().contains(size));
      m.toggle(
          DockMenu.SLOTS[i],
          size + " × " + size,
          on,
          () -> {
            a.admin(p, new String[] {on ? "revoke" : "grant", u.toString(), "" + size});
            sizes(p, u, back);
          },
          free ? "Открыто без выдачи" : on ? "Выдано лично" : "Выдать лично",
          "Снятие не отменяет общие права");
    }
    m.show();
  }

  void journey(Player p, UUID u, Runnable back) {
    String name = d.nick(u);
    var m = d.new Page(p, true, "Заселение · " + name, back);
    Runnable self = () -> journey(p, u, back);
    if (p.hasPermission("archipelago.admin.grant")) {
      m.put(
          10,
          Material.CLOCK,
          "Изменить наигрыш",
          () ->
              d.ask(
                  m,
                  "Часы для " + name + " · от 0 до 1 000 000",
                  value -> {
                    if (!value.matches("[0-9]{1,7}") || Integer.parseInt(value) > 1000000) {
                      p.sendMessage("§cВведите целое число от 0 до 1 000 000.");
                      self.run();
                      return;
                    }
                    d.confirm(
                        m,
                        name + " · установить " + value + " ч",
                        () -> {
                          a.admin(p, new String[] {"playtime", "set", u.toString(), value});
                          self.run();
                        },
                        self);
                  },
                  self),
          time(a.db.player(u).seconds));
      long next = a.claims.next(u);
      if (next > System.currentTimeMillis())
        m.put(
            12,
            Material.DAYLIGHT_DETECTOR,
            "Снять ожидание",
            () ->
                d.confirm(
                    m,
                    name + " · разрешить заселение сейчас",
                    () -> {
                      a.admin(p, new String[] {"cooldown", "reset", u.toString()});
                      self.run();
                    },
                    self),
            "До " + new java.text.SimpleDateFormat("dd.MM.yyyy").format(new Date(next)));
      else m.item(12, Material.DAYLIGHT_DETECTOR, "Заселение доступно", "Ожидания нет");
    }
    if (p.hasPermission("archipelago.admin.travel")) {
      var t = a.journey.trip(u);
      if (t != null) {
        boolean available = "AVAILABLE".equals(t.status());
        String title = available ? "Отозвать перенос" : "Вернуть перенос";
        m.put(
            14,
            Material.ENDER_PEARL,
            title,
            () ->
                d.confirm(
                    m,
                    name + " · " + title,
                    () -> {
                      perm(p, "admin.travel");
                      if (p.performCommand(
                          "arch travel " + (available ? "revoke" : "grant") + " " + u + " confirm"))
                        self.run();
                    },
                    self),
            "Разовое путешествие на остров");
      } else m.item(14, Material.ENDER_PEARL, "Нет путешествия", "Нет записи о заселении");
    }
    m.show();
  }
}
