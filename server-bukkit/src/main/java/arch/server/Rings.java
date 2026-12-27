package arch.server;

import arch.Spec.Box;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** One snapshot per search. Disk reads happen on the worldgen worker, never on a player tick. */
final class Rings {
  static final int BUFFER = Ocean.BUFFER + 20;

  record Site(Box field, int ring, int radius) {}

  record Bounds(double x, double z, double radius) {
    boolean contains(Box b) {
      return b.x() - BUFFER >= x - radius
          && b.z() - BUFFER >= z - radius
          && b.x() + b.size() + BUFFER < x + radius
          && b.z() + b.size() + BUFFER < z + radius;
    }
  }

  static int round(int d) {
    return (d + 127) & ~127;
  }

  static int origin(double center, int side) {
    return (int) Math.round((center - side * .5) / 16) * 16;
  }

  static Site search(
      Box center, int n, int clearance, int depth, List<Box> used, Bounds bounds, Space space)
      throws IOException {
    int gap = Math.max(2 * BUFFER, clearance);
    int first = round((center.size() + n + 1) / 2 + gap);
    int pitch = round(n + gap);
    double cx = center.x() + center.size() * .5, cz = center.z() + center.size() * .5;
    for (int ring = 1; ring <= depth; ring++) {
      int r = first + (ring - 1) * pitch;
      int slots = Math.max(4, (int) (Math.PI * 2 * r / (n + gap)));
      int probes = Math.max(1, Math.min(8, (n + gap) / 96));
      for (int pass = 0; pass < probes; pass++)
        for (int j = 0; j < slots; j++) {
          if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
          double t = 2 * Math.PI * (j + ((ring - 1) % 2) * .5 + (double) pass / probes) / slots;
          int x = origin(cx + r * Math.cos(t), n), z = origin(cz + r * Math.sin(t), n);
          if (Math.max(Math.abs((long) x), Math.abs((long) z)) + n + BUFFER >= 29999000) continue;
          Box b = new Box(x, z, n);
          if (!bounds.contains(b)
              || b.gap(center) < gap
              || used.stream().anyMatch(other -> other.gap(b) < gap)) continue;
          if (space.empty(b)) return new Site(b, ring, r);
        }
    }
    throw new IllegalStateException("NO_OCEAN");
  }

  static final class Space {
    final List<Path> dirs = new ArrayList<>();
    final Map<Long, BitSet> regions = new HashMap<>();
    final Set<Long> loaded;

    static long key(int x, int z) {
      return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    Space(Path root, Set<Long> loaded) throws IOException {
      this.loaded = loaded;
      for (Path base : List.of(root, root.resolve("dimensions/minecraft/overworld"))) {
        if (!Files.isDirectory(base.resolve("region"))) continue;
        for (String sub : List.of("region", "entities", "poi")) dirs.add(base.resolve(sub));
      }
      if (dirs.isEmpty()) throw new IOException("Missing Overworld region directory");
    }

    BitSet read(int x, int z) throws IOException {
      long key = key(x, z);
      var bits = regions.get(key);
      if (bits != null) return bits;
      bits = new BitSet(1024);
      for (Path dir : dirs) {
        Path p = dir.resolve("r." + x + "." + z + ".mca");
        if (Files.notExists(p)) continue;
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(p)))) {
          for (int i = 0; i < 1024; i++) if (in.readInt() != 0) bits.set(i);
        } catch (EOFException incomplete) {
          bits.set(0, 1024);
        }
      }
      regions.put(key, bits);
      return bits;
    }

    boolean empty(Box b) throws IOException {
      int x1 = (b.x() - BUFFER) >> 4, z1 = (b.z() - BUFFER) >> 4;
      int x2 = (b.x() + b.size() + BUFFER - 1) >> 4, z2 = (b.z() + b.size() + BUFFER - 1) >> 4;
      for (int rz = z1 >> 5; rz <= z2 >> 5; rz++)
        for (int rx = x1 >> 5; rx <= x2 >> 5; rx++) {
          var bits = read(rx, rz);
          if (bits.isEmpty()) continue;
          int left = Math.max(x1, rx * 32) - rx * 32, right = Math.min(x2, rx * 32 + 31) - rx * 32;
          for (int z = Math.max(z1, rz * 32); z <= Math.min(z2, rz * 32 + 31); z++) {
            int row = (z & 31) * 32;
            int hit = bits.nextSetBit(row + left);
            if (hit >= 0 && hit <= row + right) return false;
          }
        }
      for (long pos : loaded) {
        int x = (int) (pos >> 32), z = (int) pos;
        if (x >= x1 && x <= x2 && z >= z1 && z <= z2) return false;
      }
      return true;
    }
  }
}
