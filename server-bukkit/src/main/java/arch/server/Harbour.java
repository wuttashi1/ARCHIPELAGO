package arch.server;

import static arch.server.Archipelago.*;
import static arch.server.Ocean.*;

import arch.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;

class Harbour {
  final Archipelago a;
  boolean changing;

  Harbour(Archipelago app) {
    a = app;
  }

  boolean enabled(String path) {
    return a.getConfig().getBoolean(path);
  }

  boolean lobby(String action) {
    return enabled(
        "starter-island.protection."
            + switch (action) {
              case "break" -> "block-break";
              case "place", "waterBuild" -> "block-place";
              case "transport" -> "boats";
              default -> action;
            });
  }

  Location point(Island i, int slot) {
    String[] values = a.db.ports.get(i.id);
    if (values == null || values[slot].isEmpty()) return a.safe(i);
    int[] xyz = Arrays.stream(values[slot].split(",")).mapToInt(Integer::parseInt).toArray();
    Location l = new Location(a.world(), xyz[0] + .5, xyz[1], xyz[2] + .5);
    if (!i.survey.contains(xyz[0], xyz[2]) || !Journey.safe(l))
      throw new IllegalStateException("NO_SAFE_LOCATION");
    return l;
  }

  void select(Island i) {
    require(!a.imports.busy() && !changing && i != null && i.free() && i.owner.equals(SYSTEM));
    point(i, 0);
    point(i, 1);
    var old = a.ocean.starter();
    changing = true;
    i.state = "RESERVED";
    a.db.checkpoint(
        i,
        "STARTER",
        0,
        "",
        null,
        () -> {
          if (old != null) old.state = "RETIRED";
          i.state = "STARTER";
          changing = false;
          a.invalidate();
        });
  }

  String meta(Island i) {
    Survey s = i.survey;
    return String.join(
        "|",
        i.id.toString(),
        i.name,
        s.biomes(),
        "" + s.area(),
        "" + s.minY(),
        "" + s.maxY(),
        s.type(),
        s.difficulty(),
        s.size(),
        i.state,
        s.world().toString(),
        s.dimension(),
        "" + s.revision(),
        s.thumbnail(),
        "" + s.span(),
        i.spec.encode().replace('|', '~'));
  }

  List<String> handle(Player p, Wire w) {
    switch (w.op()) {
      case "SURVEYS" -> {
        int page = Integer.parseInt(w.get(0));
        require(page >= 0 && page < 1000);
        require(w.get(1).equals(Survey.WATER));
        String search = w.get(2).toLowerCase(Locale.ROOT);
        require(search.length() <= 48);
        Comparator<Island> order =
            switch (w.get(6)) {
              case "AREA" -> Comparator.comparingInt(i -> -i.survey.area());
              case "DIVERSITY" ->
                  Comparator.comparingInt(i -> -i.survey.biomes().split(",").length);
              case "RANDOM" -> {
                int salt = Integer.parseInt(w.get(7));
                yield Comparator.comparingInt(i -> Objects.hash(i.id.hashCode() * salt));
              }
              default ->
                  Comparator.comparingInt(
                      i -> List.of("Easy", "Normal", "Hard").indexOf(i.survey.difficulty()));
            };
        return a.ocean.all.values().stream()
            .filter(i -> i.free() && (a.natural() || p.hasPermission("archipelago.admin.starter")))
            .filter(
                i ->
                    (i.name + " " + i.survey.biomes()).toLowerCase(Locale.ROOT).contains(search)
                        && match(w.get(3), i.survey.size())
                        && match(w.get(4), i.survey.type())
                        && match(w.get(5), i.survey.difficulty()))
            .sorted(order)
            .skip(page * 8L)
            .limit(8)
            .map(this::meta)
            .toList();
      }
      case "CHART" -> {
        var i = a.ocean.all.get(UUID.fromString(w.get(0)));
        require(i != null);
        require(!i.survey.nether() && (i.free() || i.published() && a.visible(i, p)));
        var s = i.survey;
        require(
            w.get(1).equals(s.world().toString())
                && w.get(2).equals(s.dimension())
                && w.get(3).equals("" + s.revision()));
        return List.of(w.get(0), w.get(1), w.get(2), w.get(3), s.chart());
      }
      case "JOURNEY" -> {
        command(p, true, w.fields().toArray(String[]::new));
        return a.journey.summary(p);
      }
      case "STARTER" -> {
        perm(p, "admin.starter");
        var args = new ArrayList<>(w.fields());
        if (args.equals(List.of("prepare"))) {
          perm(p, "admin.worldgen");
          a.discovery.prepare();
          var starter = a.ocean.starter();
          return List.of(starter == null ? "" : meta(starter), "SCANNING");
        }
        args.addFirst("starter");
        var result = command(p, false, args.toArray(String[]::new));
        var i = a.ocean.starter();
        return List.of(i == null ? "" : meta(i), String.join(" ", result));
      }
      default -> throw new IllegalArgumentException();
    }
  }

  static boolean match(String filter, String v) {
    return filter.isEmpty() || filter.equals(v);
  }

  List<String> complete(String[] args, String opts) {
    return Arrays.stream(opts.split(" ")).filter(s -> s.startsWith(args[args.length - 1])).toList();
  }

  static final List<String> PROTECTION =
      List.of(
          "pvp",
          "block-break",
          "block-place",
          "explosions",
          "fireSpread",
          "hostile-mob-spawning",
          "fishing",
          "boats",
          "containers",
          "switches",
          "entities");
  static final List<String> SETTINGS =
      List.of(
          "enabled",
          "one-time-teleport.enabled",
          "one-time-teleport.starter-island-only",
          "one-time-teleport.consume-on-natural-arrival",
          "starter-boat.enabled",
          "navigation.enabled",
          "navigation.compass",
          "navigation.hud",
          "navigation.show-distance");

  List<String> command(CommandSender sender, boolean personal, String[] args) {
    Player p = sender instanceof Player player ? player : null;
    String op = args.length == 0 ? "journey" : args[0];
    if (personal) {
      require(p != null);
      perm(p, "journey");
      UUID u = p.getUniqueId();
      var j = a.journey;
      if (op.equals("create") || op.equals("random")) {
        require(args.length == 1);
        perm(p, "claim");
        if (!a.natural()) {
          a.imports.automatic(p);
          return List.of(a.message(p, "RESERVING"));
        }
        try {
          var island = a.claims.pick(p, op.equals("random"));
          return List.of(a.message(p, "RESERVING") + " · " + island.name);
        } catch (IllegalStateException ex) {
          if (!a.getConfig().getBoolean("transfer.enabled", true)
              || !Set.of("NO_FREE_ISLANDS", "NO_ELIGIBLE")
                  .contains(String.valueOf(ex.getMessage()))) throw ex;
          a.imports.automatic(p);
          return List.of(a.message(p, "RESERVING"));
        }
      }
      if (op.equals("list")) {
        int page = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        require(page >= 0);
        var entries =
            a.ocean.all.values().stream()
                .filter(i -> i.free() && a.natural())
                .skip(10L * page)
                .limit(10)
                .map(i -> i.name + " " + i.survey.area() + "m² /arch claim " + i.id)
                .toList();
        if (!entries.isEmpty()) return entries;
        if (page > 0) return List.of("END_LIST");
        return List.of(a.discovery.jobs.isEmpty() ? "NO_FREE_ISLANDS" : "SCANNING");
      }
      if (j.own(u) == null && args.length == 2 && args[1].equals("sync")) return List.of();
      if (j.own(u) == null) throw new IllegalStateException("NO_ISLAND");
      switch (op) {
        case "travel", "firsttp" -> {
          if (args.length > 2 || args.length == 2 && !args[1].equalsIgnoreCase("confirm"))
            throw new IllegalArgumentException();
          j.begin(p, args.length == 2);
        }
        case "track", "sail" -> {
          var t = j.trip(u);
          a.db.trip(u, t.track(op.equals("sail") || !t.tracking()), () -> j.sync(p));
          j.navigate(p);
        }
        case "journey", "info" -> {
          if (args.length == 1) j.navigate(p);
        }
        default -> throw new IllegalArgumentException();
      }
      var t = j.trip(u);
      return List.of(
          j.own(u).name
              + " · "
              + t.status()
              + (t.completed() ? " · " + a.message(p, "COMPLETED") : ""));
    }
    String sub = args.length > 1 ? args[1] : "info";
    perm(sender, "admin." + (op.equals("islands") ? "worldgen" : op));
    a.db.log(sender.getName() + " " + String.join(" ", args));
    switch (op) {
      case "worldgen" -> {
        if (!Set.of("status", "info", "setup", "repair", "verify").contains(sub))
          throw new IllegalArgumentException();
        if (sub.equals("verify"))
          try {
            a.worldgen.verify();
            a.workers.execute(
                () -> {
                  try {
                    a.worldgen.files();
                    a.main(() -> sender.sendMessage("VERIFIED"));
                  } catch (Exception e) {
                    a.main(() -> sender.sendMessage(e.toString()));
                  }
                });
          } catch (Exception e) {
            return List.of(e.toString());
          }
        if (Set.of("setup", "repair").contains(sub))
          return List.of(
              "Stop server · python bootstrap/setup.py <jar> "
                  + (sub.equals("repair") ? "--repair" : ""));
        return List.of(a.worldgen.status());
      }
      case "islands" -> {
        if (args.length == 1) sub = "stats";
        if (!Set.of("name", "list", "stats", "prepare", "info", "preview", "rescan", "scan")
            .contains(sub)) throw new IllegalArgumentException();
        if (sub.equals("name")) {
          require(args.length >= 4);
          var item = a.ocean.all.get(UUID.fromString(args[2]));
          require(
              item != null
                  && item.owner.equals(SYSTEM)
                  && (item.free() || item.state.equals("STARTER")));
          if (item.starter()) perm(sender, "admin.starter");
          require(!changing);
          String title = clean(String.join(" ", Arrays.copyOfRange(args, 3, args.length)), 40);
          require(
              a.ocean.all.values().stream()
                  .noneMatch(other -> other != item && title.equalsIgnoreCase(other.name)));
          item.name = title;
          a.db.checkpoint(item, item.state, 0, "", null, a::invalidate);
          return List.of("OK · " + item.name);
        }
        if (sub.equals("prepare")) {
          a.discovery.prepare();
          return List.of(a.discovery.status(), "/arch islands stats · /arch islands scan stop");
        }
        if (sub.equals("scan")) {
          if (args.length > 2 && args[2].equals("stop")) {
            a.discovery.stop(a.world());
          } else {
            if (args.length > 2 && !args[2].equals("overworld"))
              return List.of("/arch islands scan overworld [radius] [x] [z]");
            var w = a.world();
            var l = p != null && p.getWorld() == w ? p.getLocation() : w.getSpawnLocation();
            int r = args.length > 3 ? Integer.parseInt(args[3]) : 10;
            a.discovery.start(
                w,
                args.length > 4 ? Integer.parseInt(args[4]) : l.getBlockX(),
                args.length > 5 ? Integer.parseInt(args[5]) : l.getBlockZ(),
                r,
                false);
          }
        }
        if (sub.equals("list"))
          return a.ocean.all.values().stream()
              .skip(args.length > 2 ? 10L * Integer.parseInt(args[2]) : 0L)
              .limit(10)
              .map(
                  i ->
                      i.id
                          + " "
                          + i.state
                          + " "
                          + i.survey.key()
                          + " "
                          + i.survey.area()
                          + " · "
                          + i.name)
              .toList();
        if (Set.of("info", "preview", "rescan").contains(sub)) {
          var i = a.ocean.all.get(UUID.fromString(args[2]));
          var s = i.survey;
          if (sub.equals("rescan")) {
            require(i.free());
            a.discovery.start(
                Bukkit.getWorld(s.world()),
                s.x() + s.span() / 2,
                s.z() + s.span() / 2,
                2 + s.span() / 32,
                false);
          }
          if (sub.equals("preview")) {
            var result = new ArrayList<String>();
            var bits = BitSet.valueOf(Base64.getDecoder().decode(i.thumbnail));
            for (int y = 0; y < 16; y++) {
              String line = "";
              for (int x = 0; x < 16; x++) line += bits.get(y * 16 + x) ? "█" : "·";
              result.add(line);
            }
            return result;
          }
          return List.of(meta(i), s.key());
        }
        return List.of(a.discovery.status());
      }
      case "travel" -> {
        UUID uid = a.target(args[2]);
        var t = a.journey.trip(uid);
        require(t != null);
        if (sub.equals("status")) return List.of(t.toString());
        require(
            args.length == 4
                && args[3].equals("confirm")
                && Set.of("reset", "grant", "revoke").contains(sub)
                && !a.journey.timers.containsKey(uid)
                && !a.journey.transit.contains(uid));
        a.db.trip(
            uid,
            t.change(
                sub.equals("revoke") ? "REVOKED" : "AVAILABLE",
                UUID.randomUUID().toString(),
                t.completed()),
            () -> {
              var user = Bukkit.getPlayer(uid);
              if (user != null) a.journey.sync(user);
            });
      }
      case "starter" -> {
        var i = a.ocean.starter();
        switch (sub) {
          case "set" -> {
            if (args.length < 3 && p == null)
              return List.of("/arch starter set <UUID> · /arch islands list");
            Island picked =
                args.length >= 3
                    ? a.ocean.all.get(UUID.fromString(args[2]))
                    : a.ocean.find(p.getLocation(), true, 0);
            if (picked == null && args.length == 2 && p.getWorld() == a.world()) {
              a.discovery.start(
                  a.world(), p.getLocation().getBlockX(), p.getLocation().getBlockZ(), 12, false);
              return List.of("Scanning · repeat /arch starter set after scan");
            }
            select(picked);
          }
          case "spawn", "harbor" -> {
            require(i != null && !changing && args.length >= 3 && args[2].equals("set"));
            Location l;
            if (args.length == 6) {
              l =
                  new Location(
                      a.world(),
                      Integer.parseInt(args[3]) + .5,
                      Integer.parseInt(args[4]),
                      Integer.parseInt(args[5]) + .5);
            } else {
              require(args.length == 3 && p != null);
              l = p.getLocation().getBlock().getLocation().add(.5, 0, .5);
            }
            require(a.ocean.find(l, false, 0) == i && Journey.safe(l));
            var v = a.db.ports.getOrDefault(i.id, new String[] {"", ""}).clone();
            v[sub.equals("spawn") ? 0 : 1] =
                l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
            a.db.ports.put(i.id, v);
            a.db.write(
                () -> a.db.sql("INSERT OR REPLACE INTO harbor VALUES(?,?,?)", i.id, v[0], v[1]),
                null);
          }
          case "tp" -> {
            require(p != null && i != null);
            require(p.teleport(point(i, 1)));
          }
          case "clear", "release" -> {
            require(!a.imports.busy() && !changing && args[args.length - 1].equals("confirm"));
            Island old = sub.equals("release") ? a.ocean.all.get(UUID.fromString(args[2])) : i;
            require(old != null && (sub.equals("clear") || old.state.equals("RETIRED")));
            changing = true;
            String state = sub.equals("clear") ? "RETIRED" : "FREE";
            a.db.checkpoint(
                old,
                state,
                0,
                "",
                null,
                () -> {
                  old.state = state;
                  changing = false;
                  a.invalidate();
                });
          }
          case "protection", "settings" -> {
            boolean protect = sub.equals("protection");
            var keys = protect ? PROTECTION : SETTINGS;
            String prefix = protect ? "starter-island.protection." : "first-journey.";
            if (args.length > 2) {
              require(
                  keys.contains(args[2])
                      && args.length == 5
                      && args[4].equals("confirm")
                      && Set.of("true", "false").contains(args[3]));
              a.getConfig().set(prefix + args[2], Boolean.parseBoolean(args[3]));
              a.saveConfig();
            }
            return keys.stream().map(k -> k + "=" + enabled(prefix + k)).toList();
          }
          case "info" -> {
            return List.of(
                i == null
                    ? "NOT_CONFIGURED"
                    : i.name
                        + " "
                        + i.id
                        + " · "
                        + i.survey.area()
                        + "m² · "
                        + i.survey.biomes()
                        + " · "
                        + Arrays.toString(
                            a.db.ports.getOrDefault(
                                i.id,
                                new String[] {
                                  Arrays.toString(i.spawn()), Arrays.toString(i.spawn())
                                })));
          }
          default -> throw new IllegalArgumentException();
        }
      }
      default -> throw new IllegalArgumentException();
    }
    return List.of("OK");
  }
}
