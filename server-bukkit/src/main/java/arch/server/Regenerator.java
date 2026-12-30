package arch.server;

import static arch.server.Archipelago.*;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Queue state belongs to the main thread. A job launches exactly one loopback-only Fabric JVM. */
final class Regenerator {
  record Job(UUID user, Spec project, Relief.Origin from, String profile, String digest) {}

  final Imports transfer;
  final Archipelago a;
  final Path runtime = Path.of("arch-fabric").toAbsolutePath().normalize();
  final Path source;
  final boolean enabled;
  final int heap, cpu, timeout;
  final ArrayDeque<Job> queue = new ArrayDeque<>();
  volatile Path folder;
  volatile Process child;
  volatile int percent;
  volatile boolean closed;
  Job running;
  final TickBudget pace = new TickBudget();
  final java.lang.reflect.Method average = averageMethod();
  int previous = -1;
  double mspt;

  static java.lang.reflect.Method averageMethod() {
    try {
      return Bukkit.class.getMethod("getAverageTickTime");
    } catch (ReflectiveOperationException e) {
      return null;
    }
  }

  String mode() {
    return pace.permits() == 0 ? "PAUSED" : pace.permits() <= 3 ? "SLOW" : "ACTIVE";
  }

  void measure() {
    if (average != null && a.ticks % 5 == 0) {
      try {
        mspt = ((Number) average.invoke(null)).doubleValue();
      } catch (ReflectiveOperationException ignored) {
        mspt = 0;
      }
    }
    pace.tick(System.nanoTime(), mspt);
    if ((running != null || !queue.isEmpty()) && previous != pace.permits()) {
      previous = pace.permits();
      a.getLogger()
          .info(
              String.format(
                  Locale.ROOT,
                  "REGEN5 %s · %.2f TPS · %.1f ms · permits=%d · %d%%",
                  mode(),
                  pace.tps(),
                  mspt,
                  previous,
                  percent));
    }
  }

  Regenerator(Imports transfer) {
    this.transfer = transfer;
    a = transfer.a;
    source = Bukkit.getWorldContainer().toPath().resolve(a.worldName);
    var c = a.getConfig();
    enabled = transfer.oceanMode && c.getBoolean("transfer.generator.enabled", true);
    heap = Math.clamp(c.getInt("transfer.generator.memory-mib", 3072), 2048, 8192);
    cpu = Math.clamp(c.getInt("transfer.generator.cores", 4), 2, 12);
    timeout = Math.clamp(c.getInt("transfer.generator.timeout-minutes", 120), 5, 360);
  }

  List<String> enqueue(Player p, Wire w) {
    if (!enabled || !a.getConfig().getBoolean("transfer.enabled", true))
      throw new IllegalStateException("INCOMPATIBLE");
    require(w.fields().size() == 6 && Packs.PROFILE.fingerprint().equals(w.get(3)));
    Spec s = Spec.read(w.get(0));
    var from = new Relief.Origin(Integer.parseInt(w.get(1)), Integer.parseInt(w.get(2)));
    String profile = w.get(4), digest = w.get(5);
    require(from.generation(s, profile, digest).equals(s));
    if (!Files.isRegularFile(runtime.resolve("SHA256SUMS")))
      throw new IllegalStateException("GENERATOR_MISSING");
    var user = p.getUniqueId();
    transfer.check(p, s);
    if (user.equals(transfer.owner)
        || queue.stream().anyMatch(j -> j.user.equals(user))
        || queue.size() >= 8
        || a.ocean.all.size() >= 4096
        || a.journey.locked(user)) throw new IllegalStateException("BUSY");
    long now = System.currentTimeMillis();
    transfer.cooldown.values().removeIf(t -> t <= now);
    if (transfer.cooldown.containsKey(user)) throw new IllegalStateException("BUSY");
    transfer.cooldown.put(user, now + 90000);
    queue.addLast(new Job(user, s, from, profile, digest));
    return List.of("" + queue.size());
  }

  void update(Job job, int pos) {
    Player p = Bukkit.getPlayer(job.user);
    if (p != null && a.session(job.user).hello)
      a.send(
          p,
          Wire.request(
              "GENERATION",
              job.project.id().toString(),
              "" + pos,
              "" + (pos == 0 ? percent : 0),
              mode()));
  }

  void tick() {
    if (!enabled) return;
    measure();
    if (a.ticks % 20 == 0) {
      if (running != null) update(running, 0);
      int pos = 1;
      for (var job : queue) update(job, pos++);
    }
    if (pace.permits() == 0
        || queue.isEmpty()
        || transfer.busy()
        || a.claims.active != null
        || a.landing.busy()
        || !a.discovery.jobs.isEmpty()) return;
    Job j = queue.removeFirst();
    Player player = Bukkit.getPlayer(j.user);
    if (player == null) return;
    try {
      if (!a.getConfig().getBoolean("transfer.enabled", true)
          || a.journey.locked(j.user)
          || a.ocean.all.size() >= 4096) throw new IllegalStateException("BUSY");
      transfer.approval = transfer.check(player, j.project);
      transfer.owner = j.user;
      transfer.spec = j.project;
      transfer.working = true;
      a.session(j.user).token = null;
      percent = 0;
      running = j;
      a.workers.execute(() -> run(j));
    } catch (Exception e) {
      if (running == null) a.tell(j.user, "ERROR", err(e));
      else transfer.failed(e);
    }
  }

  void verifyRuntime(Path mods, String profile) throws Exception {
    if (!Files.readString(runtime.resolve("profile")).strip().equals(profile))
      throw new IllegalStateException("GENERATOR_PROFILE");
    var listed = new HashSet<Path>();
    for (String line : Files.readAllLines(runtime.resolve("SHA256SUMS"))) {
      String[] parts = line.split("  ", 2);
      if (parts.length != 2 || !parts[1].matches("(lib|mods)/[a-zA-Z0-9_+.-]+[.]jar"))
        throw new IOException("Manifest");
      Path file = runtime.resolve(parts[1]);
      if (!listed.add(file)
          || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
          || !Spec.hash(Files.readAllBytes(file)).equals(parts[0]))
        throw new IOException("Runtime integrity " + file.getFileName());
      if (parts[1].startsWith("mods/")) Files.copy(file, mods.resolve(file.getFileName()));
    }
    try (var files = Files.list(runtime.resolve("lib"))) {
      if (!files.allMatch(listed::contains)) throw new IOException("Unexpected library");
    }
    if (!Files.isRegularFile(mods.resolve("ArchipelagoGenerator-26.2.jar")))
      throw new IOException("Missing generator");
  }

  void run(Job job) {
    try {
      Path dir = Files.createTempDirectory(runtime, "job-");
      folder = dir;
      if (Files.getFileStore(dir).getUsableSpace()
          < 1_000_000_000L + job.project.size() * (long) job.project.size() * 600)
        throw new IOException("Generator disk space");
      pace.checkpoint();
      verifyRuntime(Files.createDirectory(dir.resolve("mods")), job.profile);
      Packs.install(source.resolve("datapacks"), dir.resolve("source"), true);
      var eula = new Properties();
      try (var in = Files.newInputStream(Path.of("eula.txt"))) {
        eula.load(in);
      }
      if (!Boolean.parseBoolean(eula.getProperty("eula"))) throw new IOException("EULA");
      Files.copy(Path.of("eula.txt"), dir.resolve("eula.txt"));
      Files.writeString(
          dir.resolve("server.properties"),
          "server-ip=127.0.0.1\nserver-port=0\nlevel-name=source\nlevel-seed="
              + job.project.seed()
              + "\ninitial-enabled-packs=vanilla,"
              + String.join(",", Packs.ids())
              + "\n"
              + "white-list=true\n"
              + "max-players=1\n"
              + "view-distance=2\n"
              + "simulation-distance=3\n"
              + "pause-when-empty-seconds=-1\n"
              + "max-tick-time=180000\n");
      try (var out = new DataOutputStream(Files.newOutputStream(dir.resolve("request.bin")))) {
        out.writeUTF(job.project.encode());
        out.writeInt(job.from.x());
        out.writeInt(job.from.z());
      }
      var log = runtime.resolve("latest.log");
      var java =
          Path.of(
              System.getProperty("java.home"),
              "bin",
              File.separatorChar == '\\' ? "java.exe" : "java");
      var pb =
          new ProcessBuilder(
              java.toString(),
              "-Xmx" + heap + "M",
              "-XX:ActiveProcessorCount=" + cpu,
              "-cp",
              runtime.resolve("lib") + File.separator + "*",
              "net.fabricmc.loader.impl.launch.knot.KnotServer",
              "nogui");
      if (File.separatorChar == '/' && Files.isExecutable(Path.of("/usr/bin/nice"))) {
        var commands = new ArrayList<>(pb.command());
        commands.addFirst("10");
        commands.addFirst("-n");
        commands.addFirst("/usr/bin/nice");
        pb.command(commands);
      }
      pb.directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
      pb.environment()
          .keySet()
          .removeIf(
              k ->
                  !Set.of(
                          "PATH",
                          "SYSTEMROOT",
                          "WINDIR",
                          "TEMP",
                          "TMP",
                          "HOME",
                          "TMPDIR",
                          "LANG",
                          "USERPROFILE",
                          "APPDATA",
                          "LOCALAPPDATA")
                      .contains(k.toUpperCase(Locale.ROOT)));
      if (closed) throw new InterruptedIOException();
      a.getLogger()
          .info(
              "REGEN5 starting " + job.project.size() + " " + job.profile + " " + job.project.id());
      var control = new WorkerControl(dir);
      pace.checkpoint();
      control.signal(pace.permits());
      Process process = pb.start();
      child = process;
      try {
        process.getOutputStream().close();
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(timeout);
        long last = System.nanoTime(), hard = deadline + TimeUnit.MINUTES.toNanos(60);
        while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
          long now = System.nanoTime();
          if (pace.permits() == 0) deadline = Math.min(hard, deadline + now - last);
          last = now;
          control.signal(pace.permits());
          if (closed || System.nanoTime() > deadline) throw new IOException("Generator timeout");
          try {
            percent =
                Math.max(
                    percent,
                    Math.clamp(Integer.parseInt(Files.readString(dir.resolve("progress"))), 0, 96));
          } catch (IOException | NumberFormatException ignored) {
          }
        }
        if (process.exitValue() != 0
            || !Files.isRegularFile(dir.resolve("complete"))
            || !Files.readString(dir.resolve("complete")).equals(job.project.id().toString()))
          throw new IOException("Generator failed, see arch-fabric/latest.log");
      } finally {
        if (process.isAlive()) {
          process.destroyForcibly();
          process.waitFor(15, TimeUnit.SECONDS);
        }
        child = null;
      }
      pace.checkpoint();
      percent = 96;
      byte[] raw = Files.readAllBytes(dir.resolve("surface"));
      var plan =
          new LandingPlan(
              Cargo.decode(Files.readAllBytes(dir.resolve("structures")), job.project.size()),
              new Relief(job.project, raw),
              raw);
      plan.regenerated = true;
      plan.pace = pace;
      Volume.preflight(dir, job.project.size(), plan);
      percent = 97;
      boolean equal = Spec.hash(raw).equals(job.digest);
      a.getLogger()
          .info(
              "REGEN5 verified · surface match="
                  + equal
                  + " · frames="
                  + Strata.side(job.project.size()) * Strata.side(job.project.size()));
      a.main(
          () -> {
            if (running != job) return;
            try {
              Player p = Bukkit.getPlayer(job.user);
              if (p == null) throw new IllegalStateException("GENERATOR_OFFLINE");
              if (!a.getConfig().getBoolean("transfer.enabled", true) || a.journey.locked(job.user))
                throw new IllegalStateException("BUSY");
              transfer.approval = transfer.check(p, job.project);
              if (!equal)
                a.send(
                    p,
                    Wire.request(
                        "GENERATION", job.project.id().toString(), "0", "97", "DIFFERENT"));
              transfer.direct = plan;
            } catch (Exception ex) {
              transfer.failed(ex);
            }
          });
    } catch (Exception e) {
      if (!closed)
        a.main(
            () -> {
              if (running == job) transfer.failed(e);
            });
    }
  }

  void clear() {
    Path old = folder;
    folder = null;
    running = null;
    previous = -1;
    percent = 0;
    if (old != null) java.util.concurrent.CompletableFuture.runAsync(() -> discard(old));
  }

  void discard(Path dir) {
    if (!dir.getParent().equals(runtime) || !dir.getFileName().toString().startsWith("job-"))
      return;
    try (var files = Files.walk(dir)) {
      for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
    } catch (IOException ex) {
      a.getLogger().warning("Generator temporary directory " + dir + " " + ex);
    }
  }

  void close() {
    closed = true;
    var p = child;
    if (p != null) p.destroyForcibly();
  }
}
