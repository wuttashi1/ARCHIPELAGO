package arch;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

public final class Packs {
  public static final String LOCK = "worldgen.lock.json";

  public record Entry(
      String file, String sourceFile, String url, String sha512, String version, String dimension) {
    public String id() {
      return "file/" + file;
    }

    void validate(Path path) throws Exception {
      if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > LIMIT)
        throw new IOException("Missing or oversized " + path);
      try (var zip = new ZipFile(path.toFile())) {
        var seen = new HashSet<String>();
        long sum = 0;
        for (var e : Collections.list(zip.entries())) {
          String key = e.getName().toLowerCase(Locale.ROOT);
          if (key.contains(":")
              || key.contains("\\")
              || key.startsWith("/")
              || key.contains("//")
              || Arrays.stream(key.split("/")).anyMatch(k -> k.equals("..") || k.equals("."))
              || !seen.add(key)
              || seen.size() > 10000
              || e.getSize() < 0
              || (sum += e.getSize()) > 128L * 1024 * 1024)
            throw new IOException("Unsafe ZIP " + path + " " + key);
        }
        var meta = zip.getEntry("pack.mcmeta");
        if (meta == null || meta.getSize() > 65536)
          throw new IOException("Invalid pack.mcmeta " + path);
        var obj =
            JsonParser.parseString(
                    new String(
                        zip.getInputStream(meta).readNBytes(65536),
                        java.nio.charset.StandardCharsets.UTF_8))
                .getAsJsonObject()
                .getAsJsonObject("pack");
        if (obj == null || !obj.has("description") || !obj.has("max_format"))
          throw new IOException("Invalid metadata " + path);
      }
      if (!HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-512").digest(Files.readAllBytes(path)))
          .equals(sha512)) throw new IOException("SHA-512 mismatch " + path);
    }

    private void fetch(Path cache, boolean offline) throws Exception {
      Path dst = cache.resolve(file);
      if (Files.exists(dst)) {
        validate(dst);
        return;
      }
      Path tmp = Files.createTempFile(cache, "download", ".tmp");
      try {
        if (Files.exists(cache.resolve(sourceFile))) {
          validate(cache.resolve(sourceFile));
          Files.copy(cache.resolve(sourceFile), tmp, StandardCopyOption.REPLACE_EXISTING);
        } else {
          if (offline) throw new IOException("Offline cache miss: " + sourceFile);
          var c = (HttpURLConnection) URI.create(url).toURL().openConnection();
          c.setInstanceFollowRedirects(false);
          c.setConnectTimeout(12000);
          c.setReadTimeout(20000);
          c.setRequestProperty("User-Agent", "Archipelago/0.2 (Minecraft Java 26.2)");
          try (var in = c.getInputStream()) {
            Files.write(tmp, in.readNBytes(LIMIT + 1));
          }
        }
        validate(tmp);
        Files.move(tmp, dst, StandardCopyOption.ATOMIC_MOVE);
      } finally {
        Files.deleteIfExists(tmp);
      }
    }
  }

  static final int LIMIT = 32 * 1024 * 1024;

  public record Lock(String fingerprint, List<Entry> packs) {}

  public static final Lock PROFILE = load();

  static Lock load() {
    try (var r =
        new InputStreamReader(
            Packs.class.getResourceAsStream("/" + LOCK), java.nio.charset.StandardCharsets.UTF_8)) {
      return new Gson().fromJson(r, Lock.class);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  public static List<String> ids() {
    return PROFILE.packs.stream().map(Entry::id).toList();
  }

  private static void checkNether(Path world) throws IOException {
    Path old = world.resolve("datapacks/diabolical-islands-26.2.zip");
    if (Files.exists(old))
      throw new IOException(
          "Vanilla Nether required. Stop server and move outside datapacks: " + old);
  }

  public static void verify(Path world) throws Exception {
    checkNether(world);
    Path marker = world.resolve(".arch-profile");
    if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS))
      throw new IOException(
          "Missing "
              + marker.toAbsolutePath().normalize()
              + ". Check level-name and world.name. Stop and run bootstrap/setup.py before starting"
              + " a new world.");
    if (!Files.readString(marker).strip().equals(PROFILE.fingerprint))
      throw new IOException("Invalid " + world + "/.arch-profile");
    for (var p : PROFILE.packs) p.validate(world.resolve("datapacks").resolve(p.file));
  }

  public static void install(Path cache, Path world, boolean offline) throws Exception {
    checkNether(world);
    Files.createDirectories(cache);
    for (var p : PROFILE.packs) p.fetch(cache, offline);
    Path dir = Files.createDirectories(world.resolve("datapacks"));
    for (var p : PROFILE.packs) {
      Path file = dir.resolve(p.file);
      if (!Files.exists(file)) {
        Path tmp = Files.createTempFile(dir, "pack", ".tmp");
        try {
          Files.copy(cache.resolve(p.file), tmp, StandardCopyOption.REPLACE_EXISTING);
          p.validate(tmp);
          Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
          Files.deleteIfExists(tmp);
        }
      } else p.validate(file);
    }
    Path marker = world.resolve(".arch-profile");
    if (!Files.exists(marker)) {
      Path tmp = Files.createTempFile(world, "lock", ".tmp");
      Files.writeString(tmp, PROFILE.fingerprint);
      Files.move(tmp, marker, StandardCopyOption.ATOMIC_MOVE);
    }
    verify(world);
  }

  public static void main(String[] args) throws Exception {
    Path world = Path.of(args[1]);
    if (args[0].equals("verify")) verify(world);
    else install(Path.of(args[2]), world, Boolean.parseBoolean(args[3]));
    System.out.println("Verified " + PROFILE.fingerprint);
  }
}
