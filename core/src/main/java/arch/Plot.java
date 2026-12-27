package arch;

import static java.lang.Math.*;

import java.util.*;

/** Inclusive lattice polygon. Nonadjacent sides may neither cross nor touch. */
public record Plot(UUID island, List<Point> points) {
  public record Point(int x, int z) {}

  public Plot {
    points = List.copyOf(points);
    int n = points.size();
    if (n < 3 || n > 64 || new HashSet<>(points).size() != n) throw new IllegalArgumentException();
    long area = 0;
    for (int j = 0; j < n; j++) {
      Point a = points.get(j), b = points.get((j + 1) % n);
      if (abs((long) a.x) > 30000000
          || abs((long) a.z) > 30000000
          || abs((long) b.x - a.x) > 2048
          || abs((long) b.z - a.z) > 2048) throw new IllegalArgumentException();
      area += (long) a.x * b.z - (long) a.z * b.x;
      Point prev = points.get((j + n - 1) % n);
      if (side(prev, a, b) == 0 && (on(prev, a, b) || on(a, b, prev)))
        throw new IllegalArgumentException();
      for (int k = j + 2; k < n; k++) {
        if (j == 0 && k == n - 1) continue;
        Point c = points.get(k), d = points.get((k + 1) % n);
        if (max(min(a.x, b.x), min(c.x, d.x)) <= min(max(a.x, b.x), max(c.x, d.x))
            && max(min(a.z, b.z), min(c.z, d.z)) <= min(max(a.z, b.z), max(c.z, d.z))
            && side(a, b, c) * side(a, b, d) <= 0
            && side(c, d, a) * side(c, d, b) <= 0) throw new IllegalArgumentException();
      }
    }
    if (area == 0) throw new IllegalArgumentException();
  }

  static int side(Point a, Point b, Point p) {
    return Long.signum((long) (b.x - a.x) * (p.z - a.z) - (long) (p.x - a.x) * (b.z - a.z));
  }

  static boolean on(Point a, Point b, Point p) {
    return p.x >= min(a.x, b.x)
        && p.x <= max(a.x, b.x)
        && p.z >= min(a.z, b.z)
        && p.z <= max(a.z, b.z);
  }

  public boolean has(int x, int z) {
    Point p = new Point(x, z), a = points.getLast();
    boolean inside = false;
    for (Point b : points) {
      int sign = side(a, b, p);
      if (sign == 0 && on(a, b, p)) return true;
      if ((a.z > z) != (b.z > z) && (sign > 0) == (b.z > a.z)) inside = !inside;
      a = b;
    }
    return inside;
  }

  public String encode() {
    StringJoiner line = new StringJoiner(" ");
    line.add(island.toString());
    for (Point p : points) line.add(p.x + "," + p.z);
    return line.toString();
  }

  public static Plot parse(String line) {
    String[] words = line.split(" ");
    return new Plot(
        UUID.fromString(words[0]),
        Arrays.stream(words)
            .skip(1)
            .map(
                s -> {
                  String[] c = s.split(",");
                  return new Point(Integer.parseInt(c[0]), Integer.parseInt(c[1]));
                })
            .toList());
  }
}
