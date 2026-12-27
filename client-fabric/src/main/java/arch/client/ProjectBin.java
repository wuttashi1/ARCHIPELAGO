package arch.client;

import arch.Spec;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** A reversible move of one local card. The manifest is always moved last. */
final class ProjectBin {
  record Entry(Spec spec, Path folder, List<Path> paths, boolean favorite, boolean compared) {}

  private static boolean present(Path file) {
    return Files.exists(file, LinkOption.NOFOLLOW_LINKS);
  }

  private static void regular(Path p) throws IOException {
    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Unexpected file");
  }

  static Entry move(Path dir, Path saves, Spec s, boolean favorite, boolean compared)
      throws IOException {
    Path manifest = dir.resolve(s.id() + ".spec");
    regular(manifest);
    if (!Spec.read(Files.readString(manifest)).equals(s))
      throw new IOException("Different project");
    Path trash = dir.resolve("trash");
    Files.createDirectories(trash);
    if (!Files.isDirectory(trash, LinkOption.NOFOLLOW_LINKS)
        || !trash.toRealPath().getParent().equals(dir.toRealPath()))
      throw new IOException("Unexpected bin");
    List<Path> paths = new ArrayList<>();
    Path world = saves.resolve(Preview.folder(s));
    if (present(world)) {
      if (!Files.isDirectory(world, LinkOption.NOFOLLOW_LINKS)
          || !world.toRealPath().getParent().equals(saves.toRealPath()))
        throw new IOException("Unexpected save");
      Path marker = world.resolve(".arch-owned");
      regular(marker);
      if (!Files.readString(marker).equals(Spec.hash(s.encode())))
        throw new IOException("Unmanaged save");
      paths.add(world);
    }
    for (String ext : List.of(".png", ".surface", ".relief")) {
      Path p = dir.resolve(s.id() + ext);
      if (present(p)) {
        regular(p);
        paths.add(p);
      }
    }
    paths.add(manifest);
    Entry e =
        new Entry(
            s,
            Files.createTempDirectory(trash, s.id() + "-"),
            List.copyOf(paths),
            favorite,
            compared);
    transfer(e, false);
    return e;
  }

  static void transfer(Entry entry, boolean undo) throws IOException {
    var moved = new LinkedHashMap<Path, Path>();
    if (!Files.isDirectory(entry.folder, LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Missing trash");
    try {
      for (Path p : entry.paths) {
        Path q = entry.folder.resolve(p.getFileName());
        Path from = undo ? q : p, to = undo ? p : q;
        if (present(to) || Files.isSymbolicLink(from)) throw new IOException("Conflict");
        Files.move(from, to);
        moved.put(to, from);
      }
    } catch (IOException failure) {
      for (var pair : moved.reversed().entrySet())
        try {
          Files.move(pair.getKey(), pair.getValue());
        } catch (IOException secondary) {
          failure.addSuppressed(secondary);
        }
      throw failure;
    }
    if (undo)
      try {
        Files.delete(entry.folder);
      } catch (IOException ignored) {
      }
  }
}
