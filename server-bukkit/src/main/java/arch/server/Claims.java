package arch.server;

import static arch.server.Ocean.*;

import arch.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.*;

final class Claims {
  final Archipelago a;

  Claims(Archipelago app) {
    a = app;
  }

  record Permit(UUID uid, boolean size, boolean time, Set<Integer> sizes) {}

  Permit rights(Player p) {
    Set<Integer> sizes = new HashSet<>();
    for (int n : List.of(1000, 1500, 2000))
      if (p.hasPermission("archipelago.size." + n)) sizes.add(n);
    return new Permit(
        p.getUniqueId(),
        p.isOp() ? a.opSize : p.hasPermission("archipelago.bypass.size"),
        p.isOp() ? a.opTime : p.hasPermission("archipelago.bypass.cooldown"),
        sizes);
  }

  int limit(UUID id) {
    return Spec.limit(a.db.player(id).seconds, a.medium, a.large);
  }

  long next(UUID uid) {
    long t = a.db.player(uid).last;
    return t == 0 ? 0 : Spec.next(Instant.ofEpochMilli(t)).toEpochMilli();
  }

  Ledger.Request validate(Permit p, Spec s) {
    var island = a.ocean.all.get(s.id());
    if (island == null || !island.free() || !island.spec.equals(s))
      throw new IllegalStateException("UNAVAILABLE");
    var progress = a.db.player(p.uid);
    if (!p.time && next(p.uid) > System.currentTimeMillis())
      throw new IllegalStateException("COOLDOWN");
    if (p.size
        || s.size() <= limit(p.uid)
        || progress.grants.contains(s.size())
        || p.sizes.contains(s.size())) return null;
    return a.db.requests.values().stream()
        .filter(
            r ->
                r.owner().equals(p.uid)
                    && r.spec().equals(s)
                    && r.status().equals("APPROVED")
                    && System.currentTimeMillis() - r.changed() < 2592000000L)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("APPROVAL_NEEDED"));
  }

  // Reservoir sampling gives each eligible island the same chance without mutating the catalogue.
  Island pick(Player p, boolean random) {
    var permit = rights(p);
    if (a.imports.busy()
        || (a.landing.busy() && a.landing.result == null)
        || active != null
        || a.journey.locked(permit.uid())) throw new IllegalStateException("BUSY");
    if (!permit.time && next(permit.uid()) > System.currentTimeMillis())
      throw new IllegalStateException("COOLDOWN");
    Island choice = null;
    int count = 0;
    boolean needsApproval = false;
    for (Island candidate : a.ocean.all.values()) {
      if (!candidate.free()
          || !candidate.owner.equals(SYSTEM)
          || !candidate.survey.world().equals(a.world().getUID())) continue;
      try {
        validate(permit, candidate.spec);
      } catch (IllegalStateException ex) {
        if (!"APPROVAL_NEEDED".equals(ex.getMessage())) throw ex;
        needsApproval = true;
        continue;
      }
      if (!random) {
        if (choice == null || candidate.survey.revision() < choice.survey.revision())
          choice = candidate;
      } else if (ThreadLocalRandom.current().nextInt(++count) == 0) choice = candidate;
    }
    if (choice == null)
      throw new IllegalStateException(
          needsApproval
              ? "NO_ELIGIBLE"
              : a.discovery.jobs.isEmpty() ? "NO_FREE_ISLANDS" : "SCANNING");
    start(UUID.randomUUID(), permit, choice.spec, null);
    active.random = true;
    a.session(permit.uid()).token = null;
    return choice;
  }

  Job active;
  static final java.lang.reflect.Method PAPER = asyncMethod();

  static java.lang.reflect.Method asyncMethod() {
    try {
      return World.class.getMethod("getChunkAtAsync", int.class, int.class, boolean.class);
    } catch (NoSuchMethodException unavailable) {
      return null;
    }
  }

  class Job {
    UUID uid, id;
    Island i;
    boolean commit, cancelled, random;
    int count;

    void tick() {
      if (cancelled) {
        active = null;
        i.state = "FREE";
        return;
      }
      if (commit) return;
      try {
        a.safe(i);
      } catch (Exception e) {
        active = null;
        i.state = "FREE";
        a.tell(uid, "ERROR", "NO_SAFE_LOCATION");
        return;
      }
      commit = true;
      i.owner = uid;
      i.date = System.currentTimeMillis();
      count = 9;
      a.db.player(uid).last = i.date;

      a.db.checkpoint(
          i,
          "PUBLISHED",
          9,
          "",
          approval == null ? null : approval.change("CONSUMED", "SYSTEM", ""),
          () -> {
            i.state = "PUBLISHED";
            active = null;
            if (approval != null)
              a.db.requests.put(approval.id(), approval.change("CONSUMED", "SYSTEM", ""));
            a.db.log("CLAIM " + uid + " " + i.id);
            var user = Bukkit.getPlayer(uid);
            if (random && user != null) {
              if (a.session(uid).hello)
                a.send(user, Wire.request("JOB_STATUS", "PUBLISHED", i.id.toString()));
              user.sendMessage("§b" + a.message(user, "ISLAND_YOURS") + " §f" + i.name);
              user.sendMessage(a.message(user, "SAIL_HELP"));
            } else a.tell(uid, "JOB_STATUS", "PUBLISHED", i.id.toString());
            a.journey.owned(i);
            a.news(i, IslandNewsEvent.Kind.FOUNDED, uid);
            a.invalidate();
          });
    }

    Ledger.Request approval;
  }

  String start(UUID id, Permit permit, Spec s, Spec.Box manual) {
    if (a.imports.busy()
        || (a.landing.busy() && a.landing.result == null)
        || active != null
        || a.journey.locked(permit.uid())) throw new IllegalStateException("BUSY");
    var job = new Job();
    job.approval = validate(permit, s);
    job.id = id;
    job.uid = permit.uid();
    job.i = a.ocean.all.get(s.id());
    job.i.state = "RESERVED";
    active = job;
    return "RESERVED";
  }
}
