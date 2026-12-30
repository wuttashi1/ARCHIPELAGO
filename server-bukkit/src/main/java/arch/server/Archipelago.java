package arch.server;

import static arch.server.Ocean.*;

import arch.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

public final class Archipelago extends JavaPlugin implements PluginMessageListener {
  Ocean ocean;
  Worldgen worldgen;
  Discovery discovery;
  Journey journey;
  int buffer;
  Habitat habitat;

  World nether() {
    return Bukkit.getWorlds().stream()
        .filter(w -> w.getEnvironment() == World.Environment.NETHER)
        .findFirst()
        .orElse(null);
  }

  public boolean isPublicIsland(UUID id) {
    var i = ocean.all.get(id);
    return i != null && i.state.equals("PUBLISHED") && i.privacy.equals("PUBLIC");
  }

  void news(Island i, IslandNewsEvent.Kind kind, UUID player) {
    if (i == null
        || !isPublicIsland(i.id)
        || IslandNewsEvent.getHandlerList().getRegisteredListeners().length == 0) return;
    var s = i.survey;
    var story =
        new IslandNewsEvent.Story(
            kind,
            i.id,
            i.name,
            menu.nick(i.owner),
            menu.nick(player),
            s.span(),
            s.area(),
            s.minY(),
            s.maxY(),
            i.residents().size(),
            kind == IslandNewsEvent.Kind.FOUNDED ? s.chart() : "");
    Bukkit.getPluginManager().callEvent(new IslandNewsEvent(story));
  }

  void invalidate() {
    for (var p : Bukkit.getOnlinePlayers())
      if (session(p.getUniqueId()).hello) send(p, Wire.request("INVALIDATE"));
  }

  Ledger db;
  Guard guard;
  Landing landing;
  Imports imports;
  Commons commons;
  DockMenu menu;
  Claims claims;
  Photos photos;
  String worldName;
  int medium, large, idle, budget;
  boolean opTime, opSize;
  final ThreadPoolExecutor workers =
      new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));

  static class Session {
    final Map<UUID, Wire> replies = new LinkedHashMap<>();
    long expiry, active, window, border;
    int rate;
    UUID token;
    Spec spec;
    final Set<Long> steps = new HashSet<>();
    boolean hello, atlas, dock, dockCapable, directoryUI;
    String journeyReason = "", lastSizes = "";

    boolean accept() {
      long now = System.currentTimeMillis();
      if (now - window >= 1000) {
        rate = 0;
        window = now;
      }
      return ++rate <= 32;
    }
  }

  final Map<UUID, Session> sessions = new HashMap<>();

  Session session(UUID uid) {
    return sessions.computeIfAbsent(uid, k -> new Session());
  }

  static void require(boolean valid) {
    if (!valid) throw new IllegalStateException("NOT_ALLOWED");
  }

  static void perm(CommandSender p, String key) {
    require(p.hasPermission("archipelago." + key));
  }

  void config() {
    reloadConfig();
    if (commons != null) commons.load();
    var c = getConfig();
    String n = c.getString("world.name", "");
    int m = c.getInt("progression.300"),
        l = c.getInt("progression.500"),
        timeout = c.getInt("players.afk-timeout-seconds"),
        ms = c.getInt("generation.tick-budget-ms");
    var invalid = new ArrayList<String>();
    if (!n.matches("[a-zA-Z0-9_-]{1,48}") || worldName != null && !n.equals(worldName))
      invalid.add("world.name (must match level-name, restart to change)");
    if (!Spec.SIZES.contains(c.getInt("starter-island.size", 1000)))
      invalid.add("starter-island.size");
    if (c.getInt("version") != 1) invalid.add("version=1");
    if (m <= 0 || l <= m || l > 100000) invalid.add("progression.300 < progression.500");
    if (timeout < 15 || timeout > 900) invalid.add("players.afk-timeout-seconds (15..900)");
    if (ms < 1 || ms > 20) invalid.add("generation.tick-budget-ms (1..20)");
    for (String key :
        List.of(
            "protection.enabled",
            "generation.require-all-packs",
            "generation.nether.enabled",
            "generation.nether.portal-safe-search"))
      if (!c.getBoolean(key)) invalid.add(key + "=true");
    for (String key : List.of("generation.auto-update", "generation.nether.ownership-enabled"))
      if (!c.isBoolean(key) || c.getBoolean(key)) invalid.add(key + "=false");
    if (!"datapack".equals(c.getString("generation.mode"))) invalid.add("generation.mode=datapack");
    if (!"vanilla".equals(c.getString("generation.nether.profile")))
      invalid.add("generation.nether.profile=vanilla");
    if (c.getInt("islands.cooldown-months") != 6) invalid.add("islands.cooldown-months=6");
    if (!c.getIntegerList("islands.sizes").equals(Spec.SIZES))
      invalid.add("islands.sizes=" + Spec.SIZES);
    if (c.getInt("generation.max-concurrent-jobs") != 1)
      invalid.add("generation.max-concurrent-jobs=1");
    if (!invalid.isEmpty())
      throw new IllegalStateException(
          "plugins/Archipelago/config.yml · " + String.join(", ", invalid));
    buffer = Ocean.BUFFER;
    c.set("protection.water-buffer", buffer);
    if (c.getInt("transfer.ring-clearance", 0) < 640) c.set("transfer.ring-clearance", 640);
    worldName = n;
    medium = m;
    large = l;
    idle = timeout;
    budget = ms;
    opTime = c.getBoolean("administration.op-bypass-cooldown");
    opSize = c.getBoolean("administration.op-bypass-size-limit");
  }

  public void onEnable() {
    try {
      for (String locale : List.of("en_us", "ru_ru", "uk_ua", "de_de")) {
        var messages = new Properties();
        try (var in = getResource(locale + ".properties")) {
          messages.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
        }
        lang.put(locale, messages);
      }
      saveDefaultConfig();
      config();
      // Add new configurable defaults when upgrading an existing server.
      if (!getConfig().contains("transfer.enabled", true)
          || !getConfig().contains("starter-island.build-hours", true)) {
        getConfig().options().copyDefaults(true);
        saveConfig();
      }
      ocean = new Ocean();
      worldgen = new Worldgen(this);
      worldgen.files();
      db = new Ledger(getDataFolder().toPath(), ocean);
      discovery = new Discovery(this);
      journey = new Journey(this);
      Bukkit.getPluginManager().registerEvents(journey, this);
      guard = new Guard(this);
      claims = new Claims(this);
      landing = new Landing(this);
      imports = new Imports(this);
      habitat = new Habitat(this, imports.shelf);
      Bukkit.getPluginManager().registerEvents(habitat, this);
      Bukkit.getPluginManager().registerEvents(imports, this);
      commons = new Commons(this);
      Bukkit.getPluginManager().registerEvents(commons, this);
      menu = new DockMenu(this);
      Bukkit.getPluginManager().registerEvents(menu, this);
      photos = new Photos(this);
      Bukkit.getPluginManager().registerEvents(guard, this);
      Bukkit.getMessenger().registerIncomingPluginChannel(this, Wire.CHANNEL, this);
      Bukkit.getMessenger().registerOutgoingPluginChannel(this, Wire.CHANNEL);
      Bukkit.getScheduler().runTaskTimer(this, this::tick, 1, 1);
    } catch (Exception e) {
      getLogger().severe("Startup refused: " + e);
      Bukkit.shutdown();
    }
  }

  World world() {
    return Bukkit.getWorld(worldName);
  }

  void main(Runnable run) {
    if (isEnabled()) Bukkit.getScheduler().runTask(this, run);
  }

  void leave(UUID uid) {
    imports.quit(uid);
    sessions.remove(uid);
    photos.drop(uid);
    save(uid);
  }

  void save(UUID uid) {
    if (claims.active == null || !claims.active.commit || !claims.active.uid.equals(uid))
      db.save(db.player(uid));
  }

  public void onDisable() {
    if (imports != null && imports.surveyor != null) imports.surveyor.close();
    if (imports != null) imports.generator.close();
    workers.shutdownNow();
    if (db != null)
      try {
        sessions.keySet().forEach(this::save);
        db.close();
      } catch (Exception e) {
        getLogger().severe(e.toString());
      }
  }

  void activity(Player p, Location to) {
    var s = session(p.getUniqueId());
    if (p.getGameMode() != GameMode.SPECTATOR
        && !p.isInsideVehicle()
        && !p.isDead()
        && s.steps.add(key(to.getBlockX(), to.getBlockZ()))) {
      s.active = System.nanoTime();
      if (s.steps.size() > 512) s.steps.clear();
    }
  }

  int ticks;

  void tick() {
    if (db.error != null) {
      getLogger()
          .log(
              java.util.logging.Level.SEVERE,
              "SQLite registry failure. Stopping server.",
              db.error);
      Bukkit.shutdown();
      return;
    }
    if (ticks == 0)
      try {
        worldgen.start();
        landing.resume();
        imports.startup();
        habitat.start();
      } catch (Exception | LinkageError e) {
        getLogger()
            .log(
                java.util.logging.Level.SEVERE,
                "Worldgen verification failed. Stop and run bootstrap/setup.py before restart",
                e);
        Bukkit.shutdown();
        return;
      }
    if (ticks % 12 == 0) commons.tick();
    landing.tick();
    imports.tick();
    habitat.tick();
    discovery.tick();
    journey.tick();
    long start = System.nanoTime();
    db.tick();
    if (claims.active != null && System.nanoTime() - start < budget * 1000000L)
      claims.active.tick();
    if (++ticks % 20 != 0) return;
    photos.clean();
    menu.expire();
    for (Player p : Bukkit.getOnlinePlayers()) {
      guard.check(p);
      var uid = p.getUniqueId();
      if (!p.getName().equals(db.names.get(uid))) db.remember(uid, p.getName());
      var s = session(uid);
      if (p.getGameMode() != GameMode.SPECTATOR
          && !p.isInsideVehicle()
          && !p.isDead()
          && s.active != 0
          && System.nanoTime() - s.active < idle * 1000000000L) db.player(uid).seconds++;
      if (s.hello && s.atlas && ticks % 100 == 0) refreshSizes(p, s);
      if (ticks % 1200 == 0) save(uid);
    }
    if (ticks % 1200 == 0)
      for (var r : List.copyOf(db.requests.values()))
        if (Set.of("PENDING", "APPROVED").contains(r.status())
            && System.currentTimeMillis() - r.changed() > 2592000000L)
          db.request(r.change("EXPIRED", "SYSTEM", ""));
  }

  void refreshSizes(Player p, Session s) {
    String current = imports.sizes(p);
    if (!current.equals(s.lastSizes)) {
      s.lastSizes = current;
      send(p, Wire.request("ISLAND_SIZES", current));
    }
  }

  Location safeStart() {
    var i = ocean.starter();
    if (i != null && getConfig().getBoolean("starter-island.enabled")) return journey.point(i, 0);
    var spawn = world().getSpawnLocation();
    for (int r = 0; r <= 24; r++)
      for (int x = -r; x <= r; x++)
        for (int z = -r; z <= r; z++) {
          if (Math.max(Math.abs(x), Math.abs(z)) != r) continue;
          var l =
              world()
                  .getHighestBlockAt(
                      spawn.getBlockX() + x,
                      spawn.getBlockZ() + z,
                      HeightMap.MOTION_BLOCKING_NO_LEAVES)
                  .getLocation()
                  .add(.5, 1, .5);
          if (Journey.safe(l) && guard.at(l) == null) return l;
        }
    throw new IllegalStateException("NO_SAFE_LOCATION");
  }

  Location safe(Island i) {
    var s = i.survey;
    var loc = new Location(Bukkit.getWorld(s.world()), s.sx() + .5, s.sy(), s.sz() + .5);
    if (!Journey.safe(loc)) throw new IllegalStateException("NO_SAFE_LOCATION");
    return loc;
  }

  String owner(Island i, Player p) {
    if (i.owner.equals(SYSTEM)) return "ARCHIPELAGO";
    if (!visible(i, p)) return "—";
    Player o = Bukkit.getPlayer(i.owner);
    return o == null ? db.names.getOrDefault(i.owner, i.owner.toString()) : o.getName();
  }

  boolean visible(Island i, Player p) {
    return i.privacy.equals("PUBLIC")
        || i.owner.equals(p.getUniqueId())
        || Set.of("ADMIN", "MEMBER").contains(i.role(p.getUniqueId()))
        || p.hasPermission("archipelago.admin.teleport");
  }

  Island island(String id) {
    var i = ocean.all.get(UUID.fromString(id));
    require(i != null && i.published());
    return i;
  }

  String row(Island i, Player p) {
    boolean show = visible(i, p);
    return String.join(
        "|",
        i.id.toString(),
        i.name,
        owner(i, p),
        "" + i.box.size(),
        show ? "" + i.box.x() : "?",
        show ? "" + i.box.z() : "?",
        i.flag,
        i.color,
        "" + (show ? i.residents().size() : 0),
        i.privacy,
        "" + i.date,
        i.survey.difficulty(),
        i.survey.biomes(),
        i.survey.type(),
        i.role(p.getUniqueId()),
        i.description,
        i.motto,
        i.thumbnail);
  }

  final Map<String, Properties> lang = new HashMap<>();

  String message(Player p, String code) {
    String locale = p.getLocale().toLowerCase(Locale.ROOT);
    var bundle = lang.getOrDefault(locale, lang.get("en_us"));
    if (bundle != null && bundle.containsKey(code)) return bundle.getProperty(code);
    String[] parts =
        switch (code) {
          case "NOT_ALLOWED" -> new String[] {"Нет доступа", "Доступ заборонено", "Access denied"};
          case "COOLDOWN" ->
              new String[] {
                "Срок ожидания ещё не истёк", "Термін очікування ще не минув", "Cooldown active"
              };
          case "APPROVAL_NEEDED" ->
              new String[] {"Нужно одобрение", "Потрібне схвалення", "Approval required"};
          case "NO_SAFE_LOCATION" ->
              new String[] {"Нет безопасного места", "Немає безпечного місця", "No safe location"};
          case "BUSY" -> new String[] {"Очередь занята", "Черга зайнята", "Queue busy"};
          case "PUBLISHED" ->
              new String[] {"Остров опубликован", "Острів опубліковано", "Island published"};
          case "INVALID_SPEC" ->
              new String[] {"Проверьте параметры", "Перевірте параметри", "Invalid parameters"};
          case "MONTHS" ->
              new String[] {
                "Одна публикация за шесть месяцев",
                "Одна публікація за шість місяців",
                "One publication every six months"
              };
          default -> null;
        };
    return parts == null
        ? code
        : parts[locale.startsWith("ru") ? 0 : locale.startsWith("uk") ? 1 : 2];
  }

  String status(Player p) {
    var uid = p.getUniqueId();
    var r = db.player(uid);
    var rights = claims.rights(p);
    return r.seconds
        + "s · max "
        + (rights.size() ? 2000 : claims.limit(uid))
        + " · "
        + medium
        + "h/300 "
        + large
        + "h/500 · grants "
        + r.grantText()
        + rights.sizes()
        + " · last "
        + stamp(r.last)
        + " · next "
        + (rights.time() ? "∞" : stamp(claims.next(uid)));
  }

  static String stamp(long t) {
    return t == 0 ? "—" : Instant.ofEpochMilli(t).toString();
  }

  void send(Player p, Wire w) {
    p.sendPluginMessage(this, Wire.CHANNEL, w.bytes());
  }

  void tell(UUID uid, String op, String... args) {
    Player p = Bukkit.getPlayer(uid);
    if (p == null) return;
    if (session(uid).hello) send(p, Wire.request(op, args));
    p.sendMessage(
        "§3ARCH §7" + String.join(" ", Arrays.stream(args).map(arg -> message(p, arg)).toList()));
  }

  static String clean(String v, int max) {
    require(v.length() <= max && !v.isBlank() && v.matches("[\\p{L}\\p{N} _.'’!?(),+-]+"));
    return v;
  }

  static String err(Exception e) {
    return e instanceof IllegalStateException
            && e.getMessage() != null
            && e.getMessage().matches("[A-Z_]{1,40}")
        ? e.getMessage()
        : "INVALID_SPEC";
  }

  public void onPluginMessageReceived(String channel, Player p, byte[] raw) {
    var s = session(p.getUniqueId());
    if (!s.accept()) return;
    Wire w;
    try {
      w = Wire.decode(raw);
    } catch (Exception e) {
      send(p, Wire.request("ERROR", "INCOMPATIBLE"));
      return;
    }
    Wire reply = s.replies.get(w.id());
    if (reply == null) {
      try {
        perm(p, "use");
        require(s.hello || w.op().equals("HELLO"));
        require(
            raw.length <= 4096
                || w.op().equals("RELIEF_PART")
                || w.op().equals("PASSPORT_ASSET") && w.get(0).equals("data"));
        if (db.congested() && !w.op().equals("RELIEF_ABORT"))
          throw new IllegalStateException("BUSY");
        reply = new Wire(w.id(), w.op(), handle(p, s, w));
        reply.bytes();
      } catch (Exception ex) {
        reply = new Wire(w.id(), "ERROR", List.of(err(ex)));
      }
      if (!Set.of(
              "CHART",
              "SURVEYS",
              "CATALOG_PAGE",
              "MAP_METADATA",
              "ISLAND_DETAILS",
              "PASSPORT_METADATA")
          .contains(w.op())) {
        if (s.replies.size() >= 64) s.replies.remove(s.replies.keySet().iterator().next());
        s.replies.put(w.id(), reply);
      }
    }
    send(p, reply);
  }

  boolean natural() {
    return getConfig().getBoolean("transfer.natural-claims", false);
  }

  String residents(Island i) {
    return i.residents().stream()
        .map(menu::nick)
        .sorted(String.CASE_INSENSITIVE_ORDER)
        .limit(24)
        .collect(java.util.stream.Collectors.joining(", "));
  }

  boolean matches(Island i, Player p, String q) {
    String search = q.toLowerCase(Locale.ROOT);
    return i.name.toLowerCase(Locale.ROOT).contains(search)
        || visible(i, p)
            && (owner(i, p).toLowerCase(Locale.ROOT).contains(search)
                || i.residents().stream()
                    .anyMatch(u -> menu.nick(u).toLowerCase(Locale.ROOT).contains(search)));
  }

  List<String> handle(Player p, Session s, Wire w) {
    UUID uid = p.getUniqueId();
    switch (w.op()) {
      case "HELLO" -> {
        require(
            !s.hello
                || s.dockCapable
                    == (w.fields().contains("ATLAS4") && w.fields().contains("DOCK7")));
        s.hello = true;
        s.lastSizes = imports.sizes(p);
        s.atlas = w.fields().contains("ATLAS4");
        s.dockCapable = s.atlas && w.fields().contains("DOCK7");
        s.directoryUI = s.dockCapable && w.fields().contains("PLAYERS1");
        s.dock = s.dockCapable && !w.fields().contains("INVENTORY");
        menu.dismiss(uid);
        return List.of(
            db.identity.toString(),
            "2",
            "2",
            "CLAIM MAP PASSPORT SURVEY JOURNEY ATLAS4 DOCK7"
                + (p.hasPermission("archipelago.admin.panel") ? " PLAYERS1" : "")
                + (natural() ? " NATURAL" : "")
                + (getConfig().getBoolean("transfer.enabled", true)
                    ? (imports.generator.enabled
                        ? " RELIEF2 REGEN5"
                        : imports.oceanMode ? " RELIEF2 STRUCTURES3 SAVE4" : " RELIEF2")
                    : "")
                + ((p.hasPermission("archipelago.admin.requests")
                        || p.hasPermission("archipelago.admin.panel"))
                    ? " ADMIN"
                    : "")
                + (p.hasPermission("archipelago.admin.starter") ? " STARTER" : "")
                + (p.hasPermission("archipelago.admin.worldgen") ? " PREPARE" : ""),
            status(p),
            Packs.PROFILE.fingerprint(),
            s.lastSizes);
      }
      case "MENU_MODE" -> {
        require(
            s.dockCapable
                && w.fields().size() == 1
                && Set.of("FABRIC", "INVENTORY").contains(w.get(0)));
        menu.dismiss(uid);
        s.dock = w.get(0).equals("FABRIC");
        return List.of();
      }
      case "MENU_ACTION" -> {
        require(s.dock);
        menu.press(p, w);
        return List.of();
      }
      case "SURVEYS", "CHART", "JOURNEY", "STARTER" -> {
        return journey.handle(p, w);
      }
      case "REGENERATE", "RELIEF_BEGIN", "RELIEF_PART", "RELIEF_END", "RELIEF_ABORT" -> {
        return imports.receive(p, w);
      }
      case "LANDING" -> throw new IllegalStateException("INCOMPATIBLE");
      case "ELIGIBILITY" -> {
        return List.of(status(p));
      }
      case "CLAIM_PREPARE" -> {
        perm(p, "claim");
        Spec spec = Spec.read(w.get(0));
        require(Spec.hash(spec.encode()).equals(w.get(1)));
        require(natural());
        claims.validate(claims.rights(p), spec);
        s.spec = spec;
        s.token = UUID.randomUUID();
        s.expiry = System.nanoTime() + 60000000000L;
        return List.of(s.token.toString(), w.get(1), status(p));
      }
      case "CLAIM_CONFIRM" -> {
        perm(p, "claim");
        require(
            UUID.fromString(w.get(0)).equals(s.token)
                && System.nanoTime() < s.expiry
                && Spec.hash(s.spec.encode()).equals(w.get(1)));
        s.token = null;
        require(natural());
        return List.of(claims.start(w.id(), claims.rights(p), s.spec, null), w.id().toString());
      }
      case "CLAIM_CANCEL" -> {
        s.token = null;
        if (!w.fields().isEmpty()) {
          var j = claims.active;
          require(j != null && j.uid.equals(uid) && !j.commit && j.id.toString().equals(w.get(0)));
          j.cancelled = true;
        }
      }
      case "JOB_STATUS" -> {
        var j = claims.active;
        if (j != null && j.uid.equals(uid))
          return List.of(j.id.toString(), j.i == null ? "QUEUED" : j.i.state, "" + j.count);
        return ocean.all.values().stream()
            .filter(i -> i.owner.equals(uid))
            .map(i -> i.id + " " + i.state + " " + i.box.x() + " " + i.box.z())
            .skip(
                Math.max(
                    0, ocean.all.values().stream().filter(i -> i.owner.equals(uid)).count() - 10))
            .toList();
      }
      case "REQUEST_SUBMIT" -> {
        submit(p, w.id(), Spec.read(w.get(0)), w.get(1));
      }
      case "REQUEST_STATUS" -> {
        return requests(p, false);
      }
      case "CATALOG_PAGE", "MAP_METADATA" -> {
        int page = Integer.parseInt(w.get(0));
        require(page >= 0 && page < 100000 && w.get(2).length() <= 64);
        var stream =
            ocean.all.values().stream()
                .filter(
                    i ->
                        i.published()
                            && visible(i, p)
                            && switch (w.get(1)) {
                              case "MINE" -> i.owner.equals(uid);
                              case "RESIDENT" -> i.resident(uid);
                              default -> true;
                            }
                            && matches(i, p, w.get(2)));
        return stream
            .sorted(
                w.get(3).equals("SIZE")
                    ? Comparator.comparingInt(i -> i.box.size())
                    : Comparator.comparing(i -> i.name))
            .skip(page * 10L)
            .limit(10)
            .map(i -> row(i, p))
            .toList();
      }
      case "ISLAND_DETAILS", "PASSPORT_METADATA" -> {
        var i = island(w.get(0));
        require(visible(i, p));
        return List.of(
            row(i, p),
            i.spec.encode(),
            i.survey.chart(),
            residents(i),
            "" + i.survey.area(),
            "" + i.survey.minY(),
            "" + i.survey.maxY());
      }
      case "PROFILE_UPDATE" -> {
        update(p, island(w.get(0)), w.get(1), w.get(2));
      }
      case "MEMBERS_UPDATE" -> member(p, island(w.get(0)), target(w.get(1)), w.get(2));
      case "ADMIN" -> {
        return admin(p, w.fields().toArray(String[]::new));
      }
      case "PASSPORT_ASSET" -> {
        return photos.handle(p, w);
      }
      default -> throw new IllegalArgumentException();
    }
    return List.of("OK");
  }

  void update(Player p, Island i, String field, String value) {
    require(
        i.owner.equals(p.getUniqueId())
            || i.role(p.getUniqueId()).equals("ADMIN") && !field.equals("privacy"));
    String previousName = i.name;
    boolean listed = isPublicIsland(i.id);
    switch (field) {
      case "rename" -> i.name = clean(value, 40);
      case "description" -> {
        String text = clean(value, 160);
        if (value.equals("-")) {
          i.description = "";
          db.pending.remove(i.id);
          db.write(() -> db.sql("DELETE FROM descriptions WHERE island=?", i.id), null);
        } else {
          db.pending.put(i.id, text);
          db.write(
              () -> db.sql("INSERT OR REPLACE INTO descriptions VALUES(?,?)", i.id, text), null);
          tell(p.getUniqueId(), "MODERATION", "PENDING");
        }
      }
      case "motto" -> i.motto = clean(value, 60);
      case "privacy" -> {
        require(Set.of("PUBLIC", "HIDDEN", "CLOSED").contains(value));
        i.privacy = value;
      }
      case "flag" -> {
        Material m = Material.valueOf(value);
        require(m.isItem() && !m.isAir());
        i.flag = m.name();
      }
      case "color" -> {
        require(value.matches("[0-9A-Fa-f]{6}"));
        i.color = value;
      }
      case "option" -> {
        require(Set.of("pvp", "explosions", "fireSpread", "mobGriefing").contains(value));
        if (!i.options.add(value)) i.options.remove(value);
      }
      default -> throw new IllegalArgumentException();
    }
    String newName = i.name;
    db.checkpoint(
        i,
        i.state,
        0,
        "",
        null,
        listed && !previousName.equals(newName)
            ? () -> {
              if (i.name.equals(newName)) news(i, IslandNewsEvent.Kind.RENAMED, i.owner);
            }
            : null);
    db.log(p.getUniqueId() + " profile " + i.id + " " + field);
  }

  void member(Player p, Island i, UUID user, String role) {
    require(
        !user.equals(i.owner)
            && role.matches(
                "(ADMIN|MEMBER|BANNED|VISITOR)(:(break|place|containers|switches|entities|transport|fishing|visit|waterBuild)){0,9}"));
    require(
        i.owner.equals(p.getUniqueId())
            || i.role(p.getUniqueId()).equals("ADMIN")
                && !role.startsWith("ADMIN")
                && !i.role(user).equals("ADMIN"));
    if (!db.names.containsKey(user)
        && Bukkit.getPlayer(user) == null
        && !i.members.containsKey(user)) throw new IllegalStateException("UNKNOWN_PLAYER");
    boolean joined = !i.resident(user) && isPublicIsland(i.id);
    if (role.equals("VISITOR")) i.members.remove(user);
    else i.members.put(user, role);
    db.members(
        i,
        user,
        role,
        joined && i.resident(user)
            ? () -> {
              if (i.resident(user)) news(i, IslandNewsEvent.Kind.RESIDENT, user);
            }
            : null);
    var other = Bukkit.getPlayer(user);
    if (other != null)
      other.sendMessage(
          "§b" + i.name + " §7· " + menu.role(i.role(user)) + " · " + menu.nick(i.owner));
    invalidate();
    db.log(p.getUniqueId() + " role " + user + " " + role + " " + i.id);
  }

  void submit(Player p, UUID id, Spec spec, String why) {
    perm(p, "claim");
    var uid = p.getUniqueId();
    require(
        !db.requests.containsKey(id)
            && db.requests.values().stream()
                    .filter(r -> r.owner().equals(uid) && r.status().equals("PENDING"))
                    .count()
                < 5);
    long now = System.currentTimeMillis();
    db.request(
        new Ledger.Request(
            id,
            uid,
            p.getName(),
            spec,
            clean(why, 180),
            db.player(uid).seconds,
            now,
            "PENDING",
            "",
            "",
            now));
  }

  List<String> requests(Player p, boolean all) {
    return new ArrayList<>(db.requests.values())
        .reversed().stream()
            .filter(r -> all || r.owner().equals(p.getUniqueId()))
            .limit(12)
            .map(
                r ->
                    r.id()
                        + " "
                        + r.nick()
                        + " "
                        + r.spec().size()
                        + " "
                        + r.spec().name()
                        + " "
                        + r.status()
                        + " "
                        + r.reason()
                        + " "
                        + r.comment())
            .toList();
  }

  UUID target(String name) {
    Player p = Bukkit.getPlayerExact(name);
    if (p != null) return p.getUniqueId();
    if (name.matches("[a-fA-F0-9-]{36}")) return UUID.fromString(name);
    var matches =
        db.names.entrySet().stream()
            .filter(e -> e.getValue().equalsIgnoreCase(name))
            .map(Map.Entry::getKey)
            .limit(2)
            .toList();
    if (matches.size() != 1) throw new IllegalStateException("UNKNOWN_PLAYER");
    return matches.getFirst();
  }

  List<String> admin(CommandSender sender, String[] a) {
    String op = a[0];
    var player = sender instanceof Player p ? p : null;
    perm(
        sender,
        "admin."
            + switch (op) {
              case "create" -> "create";
              case "grant", "revoke", "cooldown", "playtime" -> "grant";
              case "island" -> "teleport";
              case "queue", "cancel" -> "queue";
              case "request", "moderate", "description" -> "requests";
              case "audit" -> "audit";
              case "reload" -> "reload";
              default -> throw new IllegalArgumentException();
            });
    String actor = player == null ? "CONSOLE" : player.getUniqueId().toString();
    db.log(actor + " " + clean(String.join(" ", a), 400));
    switch (op) {
      case "create" -> {
        UUID uid = target(a[1]);
        var i = ocean.all.get(UUID.fromString(a[2]));
        require(i != null && i.free());
        var online = Bukkit.getPlayer(uid);
        var permit =
            online == null ? new Claims.Permit(uid, false, false, Set.of()) : claims.rights(online);
        if (a[a.length - 1].equals("override")) {
          perm(sender, "bypass.size");
          perm(sender, "bypass.cooldown");
          permit = new Claims.Permit(uid, true, true, Set.of());
        }
        return List.of(claims.start(UUID.randomUUID(), permit, i.spec, null));
      }
      case "grant", "revoke", "cooldown", "playtime" -> {
        var pr = db.player(target(a[op.equals("grant") || op.equals("revoke") ? 1 : 2]));
        require(claims.active == null || !claims.active.uid.equals(pr.id));
        if (op.equals("playtime")) {
          require(a[1].equals("set"));
          long hours = Long.parseLong(a[3]);
          require(hours >= 0 && hours <= 1000000);
          pr.seconds = hours * 3600;
        } else if (op.equals("cooldown")) {
          require(a[1].equals("reset"));
          pr.last = 0;
        } else {
          int size = Integer.parseInt(a[2]);
          require(Spec.SIZES.contains(size));
          if (op.equals("grant")) pr.grants.add(size);
          else pr.grants.remove(size);
        }
        db.save(pr);
        Player recipient = Bukkit.getPlayer(pr.id);
        if (recipient != null) {
          var session = session(pr.id);
          if (session.hello && session.atlas) refreshSizes(recipient, session);
          if (op.equals("grant") || op.equals("revoke"))
            recipient.sendMessage(
                "§3◆ §f"
                    + (op.equals("grant") ? "Выдано разрешение" : "Отозвано разрешение")
                    + " §7· §b"
                    + a[2]
                    + " × "
                    + a[2]);
        }
      }
      case "request" -> {
        if (a[1].equals("list")) return requests(player, true);
        var r = db.requests.get(UUID.fromString(a[2]));
        require(r != null && r.status().equals("PENDING"));
        String state =
            switch (a[1]) {
              case "approve" -> "APPROVED";
              case "deny" -> "DENIED";
              case "changes" -> "NEEDS_CHANGES";
              default -> throw new IllegalArgumentException();
            };
        var changed =
            r.change(
                state,
                actor,
                a.length > 3
                    ? clean(String.join(" ", Arrays.copyOfRange(a, 3, a.length)), 160)
                    : "");
        db.request(changed);
        tell(r.owner(), "REQUEST_STATUS", r.id().toString(), state, changed.comment());
      }
      case "island" -> {
        require(a.length == 3 && Set.of("teleport", "info").contains(a[1]));
        var i = ocean.all.get(UUID.fromString(a[2]));
        require(i != null);
        if (a[1].equals("teleport")) {
          require(player != null);
          require(player.teleport(safe(i)));
        }
        return List.of(i.id + " " + i.name + " " + i.box + " " + i.owner);
      }
      case "queue" -> {
        var j = claims.active;
        return List.of(j == null ? "—" : j.id + " " + j.count + "/9");
      }
      case "cancel" -> {
        var j = claims.active;
        require(j != null && !j.commit && j.id.toString().equals(a[1]));
        j.cancelled = true;
      }
      case "reload" -> config();
      case "audit" -> {
        return List.copyOf(db.audit);
      }
      case "description" -> {
        if (a[1].equals("list"))
          return db.pending.entrySet().stream()
              .limit(20)
              .map(e -> e.getKey() + " " + e.getValue())
              .toList();
        var i = island(a[1]);
        require(Set.of("approve", "deny", "hide").contains(a[2]));
        String pending = db.pending.get(i.id);
        if (a[2].equals("approve")) {
          require(pending != null);
          i.description = pending;
        }
        if (a[2].equals("hide")) i.description = "";
        db.pending.remove(i.id);
        db.write(() -> db.sql("DELETE FROM descriptions WHERE island=?", i.id), null);
        db.checkpoint(i, i.state, 0, "", null, null);
        tell(i.owner, "MODERATION", i.id.toString(), a[2]);
      }
      case "moderate" -> {
        if (a[1].equals("list"))
          db.moderation(
              rows -> {
                if (player != null && player.isOnline() && session(player.getUniqueId()).hello)
                  send(player, new Wire(UUID.randomUUID(), "ADMIN", rows));
                else rows.forEach(sender::sendMessage);
              });
        else photos.moderate(UUID.fromString(a[1]), a[2]);
      }
    }
    return List.of("OK");
  }

  void border(Player p) {
    var i = guard.at(p.getLocation());
    require(i != null);
    var s = session(p.getUniqueId());
    require(System.currentTimeMillis() > s.border);
    s.border = System.currentTimeMillis() + 3000;
    p.sendMessage(
        "§3◆ §f"
            + i.name
            + " §8· §b"
            + buffer
            + " блоков воды от берега §7· частицы в радиусе 32 блоков");
    var l = p.getLocation();
    for (int x = l.getBlockX() - 32; x <= l.getBlockX() + 32; x += 2)
      for (int z = l.getBlockZ() - 32; z <= l.getBlockZ() + 32; z += 2) {
        if (i.protects(x, z, buffer) != i.protects(x + 2, z, buffer)
            || i.protects(x, z, buffer) != i.protects(x, z + 2, buffer))
          p.spawnParticle(Particle.END_ROD, x, l.getY() + 1, z, 1, 0, 0, 0, 0);
      }
  }

  public boolean onCommand(CommandSender sender, Command command, String label, String[] a) {
    try {
      String op = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
      if (a.length > 0) a[0] = op;
      if (sender instanceof Player user) {
        perm(user, "use");
        require(session(user.getUniqueId()).accept());
        if (db.congested()) throw new IllegalStateException("BUSY");
      }
      if (!command.getName().equals("island") && op.equals("fauna")) {
        perm(sender, "admin.worldgen");
        if (a.length == 2 && a[1].equals("sync")) habitat.scan();
        sender.sendMessage(habitat.status());
        return true;
      }
      if (sender instanceof Player user && menu.route(user, command.getName().equals("island"), a))
        return true;
      if (command.getName().equals("island")
          || Set.of("starter", "travel", "worldgen").contains(op)
          || op.equals("islands") && a.length > 1 && !a[1].matches("[0-9]+")) {
        journey
            .command(sender, command.getName().equals("island"), a)
            .forEach(v -> sender.sendMessage(sender instanceof Player p ? message(p, v) : v));
        return true;
      }
      if (op.equals("admin")) {
        admin(sender, Arrays.copyOfRange(a, 1, a.length)).forEach(sender::sendMessage);
        return true;
      }
      if (!(sender instanceof Player p) || op.equals("help")) {
        sender.sendMessage(
            "/arch status | islands | map | border | island | member | flag | privacy | request |"
                + " requests | claim | admin");
        return true;
      }
      var uid = p.getUniqueId();
      var session = session(uid);

      switch (op) {
        case "status" -> p.sendMessage(status(p));
        case "requests" ->
            menu.lines(p, false, "Мои заявки", requests(p, false), 0, () -> menu.home(p));
        case "request" -> {
          if (a[1].equals("status"))
            menu.lines(p, false, "Мои заявки", requests(p, false), 0, () -> menu.home(p));
          else {
            require(a[1].equals("create"));
            if (!natural()) throw new IllegalStateException("USE_WORKSHOP");
            var spec = ocean.all.get(UUID.fromString(a[2])).spec;
            submit(
                p, UUID.randomUUID(), spec, String.join(" ", Arrays.copyOfRange(a, 3, a.length)));
            p.sendMessage("OK /arch requests");
          }
        }
        case "claim" -> {
          perm(p, "claim");
          if (!natural()) throw new IllegalStateException("USE_WORKSHOP");
          if (a[1].equals("confirm")) {
            require(
                session.token != null
                    && System.nanoTime() < session.expiry
                    && session.token.toString().equals(a[2]));
            session.token = null;
            p.sendMessage(claims.start(UUID.randomUUID(), claims.rights(p), session.spec, null));
          } else {
            Spec spec;
            if (a[1].equals("approved")) {
              var r = db.requests.get(UUID.fromString(a[2]));
              require(r.owner().equals(uid) && r.status().equals("APPROVED"));
              spec = r.spec();
            } else spec = ocean.all.get(UUID.fromString(a[1])).spec;
            require(natural());
            claims.validate(claims.rights(p), spec);
            session.spec = spec;
            session.token = UUID.randomUUID();
            session.expiry = System.nanoTime() + 60000000000L;
            p.sendMessage(message(p, "MONTHS") + " UTC · /arch claim confirm " + session.token);
          }
        }
        case "border" -> border(p);
        case "islands", "map" ->
            ocean.all.values().stream()
                .filter(i -> i.published() && visible(i, p))
                .skip(a.length > 1 ? Math.multiplyExact(10, Integer.parseInt(a[1])) : 0)
                .limit(10)
                .forEach(i -> p.sendMessage(menu.summary(i)));
        case "island" -> {
          var i = island(a[2]);
          if (a[1].equals("info")) {
            require(visible(i, p));
            p.sendMessage(menu.summary(i));
          } else update(p, i, a[1], String.join(" ", Arrays.copyOfRange(a, 3, a.length)));
        }
        case "member" ->
            member(
                p,
                island(a[2]),
                target(a[3]),
                switch (a[1]) {
                  case "add" -> "MEMBER";
                  case "remove" -> "VISITOR";
                  case "role" -> a[4].toUpperCase(Locale.ROOT);
                  default -> throw new IllegalArgumentException();
                });
        case "flag", "privacy" -> update(p, island(a[1]), op, a[2]);
        default -> throw new IllegalArgumentException();
      }
      if (Set.of("member", "privacy", "flag").contains(op)
          || op.equals("island") && !a[1].equals("info"))
        p.sendMessage("§a✓ " + message(p, "SAVED"));
    } catch (IllegalArgumentException | IndexOutOfBoundsException | NullPointerException ex) {
      sender.sendMessage("§e" + usage(command.getName().equals("island"), a));
    } catch (Exception ex) {
      sender.sendMessage("ARCH / " + (sender instanceof Player p ? message(p, err(ex)) : err(ex)));
    }
    return true;
  }

  String usage(boolean personal, String[] args) {
    if (personal)
      return "/island menu | create | atlas | projects | map | find <ник> | mine | residents | add"
          + " <ник> | remove <ник> | info | travel | track | status";
    return "/arch menu | status | map | requests | island info <id> | member <add/remove/role> <id>"
        + " <ник> [роль] | admin menu";
  }

  public List<String> onTabComplete(CommandSender p, Command cmd, String label, String[] a) {
    if (a.length == 0) return List.of();
    boolean own = cmd.getName().equals("island"),
        admin = p.hasPermission("archipelago.admin.panel");
    String op = a[0].toLowerCase(Locale.ROOT);
    String opts = "";
    if (a.length == 1)
      opts =
          (own
                  ? "help menu create random travel firsttp track journey info map list find mine"
                      + " residents add remove atlas projects border status"
                  : "help menu status islands requests request claim map border island member flag"
                      + " privacy")
              + (admin ? (own ? " admin" : " admin starter travel zone worldgen") : "");
    else if (a.length == 2) {
      if (own)
        opts =
            switch (op) {
              case "travel", "firsttp" -> "confirm";
              case "add", "remove", "find" -> String.join(" ", db.names.values());
              default -> "";
            };
      else
        opts =
            switch (op) {
              case "starter" -> "set spawn harbor tp info protection clear settings release";
              case "travel" -> "status reset grant revoke";
              case "worldgen" -> "status verify setup repair info";
              case "islands" -> admin ? "prepare scan list stats info preview rescan name" : "";
              case "admin" ->
                  "menu players create grant revoke cooldown playtime request island queue cancel"
                      + " reload audit moderate description";
              case "island" -> "info rename description motto color option";
              case "member" -> "add remove role";
              case "request" -> "create status";
              case "claim" -> natural() ? "approved confirm" : "";
              default -> "";
            };
    } else if (!own && op.equals("member")) {
      if (a.length == 4) opts = String.join(" ", db.names.values());
      if (a.length == 5 && a[1].equals("role")) opts = "MEMBER ADMIN BANNED VISITOR";
    }
    return Arrays.stream(opts.split(" "))
        .filter(
            x ->
                !x.isBlank()
                    && x.regionMatches(true, 0, a[a.length - 1], 0, a[a.length - 1].length()))
        .distinct()
        .sorted()
        .limit(50)
        .toList();
  }
}
