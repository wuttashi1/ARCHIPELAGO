package arch.client;

import arch.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

final class Library {
  static final Minecraft mc = Minecraft.getInstance();
  static final Path dir = mc.gameDirectory.toPath().resolve("archipelago"),
      photos = dir.resolve("photos"),
      exports = dir.resolve("exports");
  static final ExecutorService worker =
      new ThreadPoolExecutor(
          1,
          1,
          1,
          TimeUnit.MINUTES,
          new ArrayBlockingQueue<>(64),
          Thread.ofPlatform().daemon().name("Archipelago images").factory());
  static final List<Card> cards = new ArrayList<>();
  static final Set<UUID> favorites = new HashSet<>(), compare = new LinkedHashSet<>();
  static final Set<String> stars = new HashSet<>();
  static volatile boolean busy;
  static volatile boolean fabricMenu = true;
  static int cacheMB = 512;
  static ServerData back;
  static Spec current;

  record Surface(int[] pixels, int peak, int percent) {}

  record Card(Spec s, Surface map, String label) {}

  static Card sample(Spec s) {
    Path path = dir.resolve(s.id() + ".surface");
    if (Files.exists(path))
      try (var in = new DataInputStream(Files.newInputStream(path))) {
        int[] c = new int[4096];
        for (int i = 0; i < c.length; i++) c[i] = in.readInt();
        Passport.remember(s, c);
        return new Card(s, new Surface(c, in.readInt(), in.readInt()), "Tectonic · 64×64");
      } catch (IOException e) {
        error(e);
      }
    return new Card(s, null, "26.2 · " + Panel.tr("preview"));
  }

  static void measured(Spec s, Surface map) {
    worker.execute(
        () -> {
          try (var out =
              new DataOutputStream(Files.newOutputStream(dir.resolve(s.id() + ".surface")))) {
            for (var pixel : map.pixels) out.writeInt(pixel);
            out.writeInt(map.peak);
            out.writeInt(map.percent);
            Passport.remember(s, map.pixels);
            var image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, 64, 64, map.pixels, 0, 64);
            Files.write(dir.resolve(s.id() + ".png"), Pictures.encode(image, false, 1));
            mc.execute(
                () ->
                    cards.replaceAll(
                        c -> c.s.equals(s) ? new Card(s, map, "Tectonic · 64×64") : c));
          } catch (Exception e) {
            error(e);
          }
        });
  }

  static void error(Exception e) {
    mc.execute(() -> Link.notice = "! " + e.getClass().getSimpleName());
  }

  static void init() {
    worker.execute(
        () -> {
          try {
            Files.createDirectories(photos);
            Files.createDirectories(exports);
            if (Files.exists(dir.resolve("favorites")))
              for (String line : Files.readAllLines(dir.resolve("favorites"))) {
                if (line.equals("D0")) fabricMenu = false;
                else if (line.startsWith("S")) mc.execute(() -> stars.add(line.substring(1)));
                else if (line.startsWith("M"))
                  cacheMB = Math.clamp(Integer.parseInt(line.substring(1)), 64, 8192);
                else mc.execute(() -> favorites.add(UUID.fromString(line)));
              }
            try (var paths = Files.list(dir)) {
              for (Path p :
                  paths
                      .filter(v -> v.getFileName().toString().endsWith(".spec"))
                      .sorted(Comparator.comparingLong(v -> v.toFile().lastModified()))
                      .toList()) {
                try {
                  Card c = sample(Spec.read(Files.readString(p)));
                  mc.execute(() -> cards.addFirst(c));
                } catch (Exception e) {
                  error(e);
                }
              }
            }
          } catch (Exception e) {
            error(e);
          }
        });
  }

  static void save() {
    List<String> lines = new ArrayList<>();
    lines.add("M" + cacheMB);
    if (!fabricMenu) lines.add("D0");
    favorites.forEach(i -> lines.add(i.toString()));
    stars.forEach(i -> lines.add("S" + i));
    worker.execute(
        () -> {
          try {
            Files.write(dir.resolve("favorites"), lines);
          } catch (Exception e) {
            error(e);
          }
        });
  }

  static void open(Spec s) {
    if (mc.getCurrentServer() != null) back = mc.getCurrentServer();
    current = s;
    Preview.open(mc, s, new TitleScreen());
  }

  static void reconnect() {
    if (back != null)
      ConnectScreen.startConnecting(
          new TitleScreen(), mc, ServerAddress.parseString(back.ip), back, false, null);
  }

  static boolean preview() {
    return Preview.active(mc, current);
  }

  static void trim(boolean clear) {
    Path saves = mc.gameDirectory.toPath().resolve("saves").toAbsolutePath().normalize();
    var keep = new HashSet<>(favorites);
    if (current != null) keep.add(current.id());
    var list = cards.stream().map(Card::s).toList();
    worker.execute(
        () -> {
          try {
            List<Path> worlds = new ArrayList<>();
            long bytes = 0;
            for (Spec s : list) {
              Path p = saves.resolve(Preview.folder(s)).normalize();
              if (keep.contains(s.id())
                  || !p.getParent().equals(saves)
                  || !Files.isRegularFile(p.resolve(".arch-owned"))
                  || Files.isSymbolicLink(p)
                  || !Files.readString(p.resolve(".arch-owned")).equals(Spec.hash(s.encode())))
                continue;
              worlds.add(p);
            }
            worlds.sort(
                Comparator.comparingLong(
                        (Path v) -> v.resolve(".arch-owned").toFile().lastModified())
                    .reversed());
            for (Path p : worlds) {
              try (var paths = Files.walk(p)) {
                var files = paths.sorted(Comparator.reverseOrder()).toList();
                if (files.stream().anyMatch(Files::isSymbolicLink)) continue;
                bytes += files.stream().mapToLong(v -> v.toFile().length()).sum();
                if (clear || bytes > cacheMB * 1048576L) {
                  for (Path v : files) if (v.normalize().startsWith(p)) Files.deleteIfExists(v);
                }
              }
            }
          } catch (Exception e) {
            error(e);
          }
        });
  }
}
