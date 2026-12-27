package arch.server;

import arch.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import org.bukkit.*;

final class Worldgen {
  final Archipelago a;

  Worldgen(Archipelago app) {
    a = app;
  }

  void files() throws Exception {
    Path w = Bukkit.getWorldContainer().toPath().resolve(a.worldName);
    if (!Bukkit.getBukkitVersion().matches("26[.]2(-|[.]build[.]).*"))
      throw new IllegalStateException("Expected 26.2");
    a.getLogger().info("World directory " + w.toAbsolutePath().normalize());
    Packs.verify(w);
  }

  static Object read(Object o, String name) throws Exception {
    return o.getClass().getMethod(name).invoke(o);
  }

  void verify() throws Exception {
    var w = a.world();
    var n = a.nether();
    if (w == null) throw new IllegalStateException("Missing Overworld " + a.worldName);
    var packs =
        ((Collection<?>)
                read(
                    read(read(read(w, "getHandle"), "getServer"), "getPackRepository"),
                    "getSelectedIds"))
            .stream().map(Object::toString).toList();
    a.getLogger().info("Enabled " + packs);
    var expected = Packs.ids();
    var missing = expected.stream().filter(id -> !packs.contains(id)).toList();
    if (!missing.isEmpty())
      throw new IllegalStateException("Missing enabled Overworld packs " + missing);
    if (!packs.stream().filter(expected::contains).toList().equals(expected))
      throw new IllegalStateException("Expected Overworld pack order " + expected);
    if (n == null
        || w.getGenerator() != null
        || n.getGenerator() != null
        || w.getSeaLevel() != 63
        || n.getSeaLevel() != 32
        || n.getMinHeight() != 0
        || n.getMaxHeight() != 256)
      throw new IllegalStateException(
          "Expected sea 63 and vanilla Nether (32 0 256), got "
              + Bukkit.getWorlds()
              + " "
              + (n == null
                  ? "missing Nether"
                  : n.getSeaLevel() + " " + n.getMinHeight() + " " + n.getMaxHeight()));
    Object handle = read(n, "getHandle");
    Object access = read(handle, "registryAccess");
    if (!Double.valueOf(8).equals(read(read(handle, "dimensionType"), "coordinateScale")))
      throw new IllegalStateException("Nether scale");
    var required = new HashSet<>(List.of("tectonic", "geophilic", "structory"));
    Class<?> reg = Class.forName("net.minecraft.core.Registry");
    for (Object entry :
        ((Stream<?>)
                Class.forName("net.minecraft.core.RegistryAccess")
                    .getMethod("registries")
                    .invoke(access))
            .toList()) {
      if (!read(entry, "key").toString().contains("worldgen/")) continue;
      for (Object id : (Set<?>) reg.getMethod("keySet").invoke(read(entry, "value"))) {
        String namespace = id.toString().split(":")[0];
        if (namespace.equals("diabolical_islands"))
          throw new IllegalStateException("Diabolical Islands is active. Vanilla Nether required");
        required.remove(namespace);
      }
    }
    if (!required.isEmpty()
        || Registry.STRUCTURE.get(NamespacedKey.fromString("structory:northern_ruin")) == null)
      throw new IllegalStateException("Missing worldgen registry " + required);
    if (a.db.worldId != null && !a.db.worldId.equals(w.getUID().toString()))
      throw new IllegalStateException("World UUID mismatch");
    for (World realm : List.of(w, n)) {
      var id = realm.getUID();
      var dim = Ocean.dim(realm);
      long seed = realm.getSeed();
      var fingerprint = Packs.PROFILE.fingerprint();
      var value = id + "/" + seed + "/" + fingerprint;
      if (!a.db.realms.getOrDefault(dim, value).equals(value)
          || a.ocean.all.values().stream()
              .anyMatch(
                  i ->
                      i.survey.dimension().equals(dim)
                          && (!id.equals(i.survey.world())
                              || seed != i.survey.seed()
                              || !fingerprint.equals(i.survey.fingerprint()))))
        throw new IllegalStateException("Binding mismatch " + dim);
    }
  }

  String status() {
    return "Worldgen mode DATAPACK · Nether VANILLA · Custom generator DISABLED · "
        + Packs.PROFILE.fingerprint()
        + " · "
        + a.db.realms;
  }

  void start() throws Exception {
    verify();
    var realms = List.of(a.world(), a.nether());
    String id = a.world().getUID().toString();
    var bindings = new ArrayList<Object[]>();
    for (World realm : realms) {
      String dim = Ocean.dim(realm);
      var uid = realm.getUID();
      long seed = realm.getSeed();
      String fingerprint = Packs.PROFILE.fingerprint();
      bindings.add(new Object[] {uid, dim, seed, fingerprint});
      a.db.realms.put(dim, uid + "/" + seed + "/" + fingerprint);
    }
    a.db.worldId = id;
    a.db.write(
        () -> {
          for (Object[] row : bindings)
            a.db.sql("INSERT OR IGNORE INTO realms VALUES(?,?,?,?)", row);
          a.db.sql("INSERT OR IGNORE INTO binding VALUES(1,?)", id);
        },
        null);
    a.getLogger().info(status());
    for (var p : Packs.PROFILE.packs()) a.getLogger().info(p.file() + " ACTIVE " + p.version());
    a.getLogger()
        .info(
            "Compatibility VERIFIED · Island registry READY · World protection ACTIVE ·"
                + " Starter Island "
                + (a.ocean.starter() == null ? "NOT_CONFIGURED" : "CONFIGURED"));
    a.discovery.resume();
    if (a.ocean.starter() == null)
      a.getLogger()
          .info("Setup: /arch islands prepare · /arch islands list · /arch starter set <UUID>");
  }
}
