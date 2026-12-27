package arch;

import static java.lang.StrictMath.*;

import java.io.IOException;
import java.util.*;

/** Version 1 of the portable relief. No block ids, entities or world coordinates. */
public final class Atoll {
  public static final int N = 96, CENTER = 48;
  public final long seed;
  public final int style, size;
  private final byte[] cells;

  public Atoll(long seed, int style, int size) {
    if (style < 0 || style > 2 || size < 0 || size > 2) throw new IllegalArgumentException();
    this.seed = seed;
    this.style = style;
    this.size = size;
    cells = new byte[N * N];
    Random random = new Random(seed);
    double a = random.nextDouble() * 6, b = random.nextDouble() * 6, c = random.nextDouble() * 6;
    for (int i = 0; i < cells.length; i++) {
      int x = i % N - CENTER, z = i / N - CENTER;
      double d = hypot(x, z), angle = atan2(z, x);
      double r =
          18
              + size * 5
              + 3 * sin(3 * angle + a)
              + 2 * cos(5 * angle + b)
              + 1.4 * sin(angle * 8 + c);
      double inland = r - d;
      double rock =
          sin(.22 * x + a) * cos(.19 * z + b)
              + .55 * cos(.37 * z + c + .15 * x)
              + .27 * sin(.64 * x - .38 * z + b);
      double h =
          inland < 0
              ? inland * .65
              : inland * (style == 1 ? .88 : style == 2 ? .29 : .5)
                  + rock * (style == 1 ? 4 : 2) * min(1, inland / 7);
      h = max(h, inland > 3 ? 1 : -31);
      // Keep a connected interior and a clear, level landing.
      if (d <= 3) h = style == 1 ? 14 : style == 2 ? 5 : 9;
      else if (d < 9) h += ((style == 1 ? 14 : style == 2 ? 5 : 9) - h) * (9 - d) / 6;
      int level = (int) floor(h);
      boolean tree =
          level >= 3
              && d > 7
              && x % 5 == 0
              && z % 5 == 0
              && random.nextDouble() < (style == 0 ? .58 : style == 1 ? .16 : .34);
      cells[i] = (byte) (level + 32 + (tree ? 128 : 0));
    }
  }

  public String payload() {
    return Base64.getEncoder().encodeToString(cells);
  }

  public static Atoll verify(long seed, int style, int size, String data) {
    if (data.length() != N * N * 4 / 3) throw new IllegalArgumentException();
    Atoll expected = new Atoll(seed, style, size);
    if (!expected.payload().equals(data)) throw new IllegalArgumentException();
    return expected;
  }

  public int height(int i) {
    return (cells[i] & 127) - 32;
  }

  public boolean tree(int i) {
    return cells[i] < 0;
  }

  public boolean rock(int i) {
    return style == 1 && height(i) > 7;
  }

  public boolean sand(int i) {
    return height(i) < (style == 2 ? 3 : 2);
  }

  public int bed(int i, int sea, int floor) {
    int h = height(i);
    if (h >= 0) return sea + h;
    double d = hypot(i % N - CENTER, i / N - CENTER);
    double t = min(1., max(0., -h / 14.0));
    t = max(t, min(1., (d - 34) / 11.));
    t = t * t * (3 - 2 * t);
    return max(floor, (int) round((sea + h) * (1 - t) + floor * t));
  }

  public Survey map(
      UUID world, long worldSeed, String profile, int startX, int startZ, int sea, String biome)
      throws IOException {
    Survey.Grid grid = new Survey.Grid(startX, startZ, N);
    Arrays.fill(grid.biomes, biome);
    for (int i = 0; i < cells.length; i++) {
      grid.y[i] = (short) (sea + height(i));
      if (height(i) < 0) continue;
      grid.colors[i] = (byte) (tree(i) ? 5 : sand(i) ? 2 : rock(i) ? 3 : 1);
      if (!tree(i)) grid.safe.set(i);
    }
    var maps = grid.find(world, Survey.WATER, worldSeed, profile, 128);
    if (maps.size() != 1) throw new IOException("Invalid island");
    var m = maps.getFirst();
    return new Survey(
        world,
        Survey.WATER,
        worldSeed,
        profile,
        m.revision(),
        m.x(),
        m.z(),
        m.span(),
        m.area(),
        m.minY(),
        m.maxY(),
        startX + CENTER,
        sea + height(CENTER * N + CENTER) + 1,
        startZ + CENTER,
        biome,
        switch (style) {
          case 0 -> "forest";
          case 1 -> "rocky";
          default -> "tropical";
        },
        m.difficulty(),
        m.land(),
        m.thumbnail(),
        m.chart());
  }
}
