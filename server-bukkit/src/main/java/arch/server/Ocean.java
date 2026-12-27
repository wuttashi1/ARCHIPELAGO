package arch.server;

import arch.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.bukkit.*;

final class Ocean {
  static final int BUFFER = 300;
  static final UUID SYSTEM = new UUID(0, 0);

  static final class Island {
    final UUID id;
    UUID owner;
    final Spec.Box box, guard;
    final Spec spec;
    final Survey survey;
    private BitSet protectedWater;

    boolean protects(int x, int z, int radius) {
      if (radius != BUFFER) return survey.near(x, z, radius);
      if (!guard.has(x, z)) return false;
      if (protectedWater == null) protectedWater = survey.shore(BUFFER);
      return protectedWater.get((z - guard.z()) * guard.size() + x - guard.x());
    }

    final String thumbnail;
    volatile String state;
    long date;
    String name,
        description = "",
        motto = "",
        flag = "COMPASS",
        color = "27B5B1",
        privacy = "PUBLIC";
    final Map<UUID, String> members = new HashMap<>();
    final Set<String> options = new HashSet<>();

    Island(UUID owner, Survey survey, String state) {
      this.owner = owner;
      this.survey = survey;
      id = survey.id();
      spec = survey.spec();
      name = spec.name();
      thumbnail = survey.thumbnail();
      this.state = state;
      box = new Spec.Box(survey.x(), survey.z(), survey.span());
      guard = box.protect();
    }

    boolean free() {
      return state.equals("FREE") && !survey.nether();
    }

    boolean starter() {
      return state.equals("STARTER") || state.equals("RETIRED");
    }

    boolean published() {
      return state.equals("PUBLISHED") || starter();
    }

    boolean live() {
      return !state.equals("RESERVED") && !state.equals("CANCELLED");
    }

    String role(UUID user) {
      return owner.equals(user) ? "OWNER" : members.getOrDefault(user, "VISITOR").split(":")[0];
    }

    boolean resident(UUID user) {
      return Set.of("MEMBER", "ADMIN").contains(role(user));
    }

    List<UUID> residents() {
      return members.keySet().stream().filter(this::resident).sorted().toList();
    }

    boolean can(UUID user, String action) {
      if (!published()) return false;
      String role = role(user);
      if (role.equals("BANNED")) return false;
      if (role.equals("OWNER") || role.equals("ADMIN")) return true;
      String custom = members.getOrDefault(user, "");
      if (custom.contains(":")) return Arrays.asList(custom.split(":")).contains(action);
      return role.equals("MEMBER") || action.equals("visit") && !privacy.equals("CLOSED");
    }

    int[] spawn() {
      return new int[] {survey.sx(), survey.sy(), survey.sz()};
    }
  }

  record Cell(UUID world, String dimension, long position) {}

  final Map<UUID, Island> all = new LinkedHashMap<>();
  private final Map<Cell, List<Island>> grid = new HashMap<>();

  static String dim(World w) {
    return w.getEnvironment() == World.Environment.NETHER ? Survey.LAVA : Survey.WATER;
  }

  static long key(int x, int z) {
    return ((long) x << 32) ^ (z & 0xffffffffL);
  }

  void register(Island i) {
    var old = all.put(i.id, i);
    if (old != null) grid.values().forEach(l -> l.remove(old));
    var b = i.guard;
    for (int x = b.x() >> 8; x <= (b.x() + b.size() - 1) >> 8; x++)
      for (int z = b.z() >> 8; z <= (b.z() + b.size() - 1) >> 8; z++)
        grid.computeIfAbsent(
                new Cell(i.survey.world(), i.survey.dimension(), key(x, z)), k -> new ArrayList<>())
            .add(i);
  }

  Island find(Location loc, boolean includeFree, int buffer) {
    if (loc == null || loc.getWorld() == null) return null;
    var w = loc.getWorld();
    int x = loc.getBlockX(), z = loc.getBlockZ();
    for (var i : grid.getOrDefault(new Cell(w.getUID(), dim(w), key(x >> 8, z >> 8)), List.of()))
      if ((includeFree || i.published()) && i.protects(x, z, buffer)) return i;
    return null;
  }

  Island starter() {
    return all.values().stream().filter(i -> i.state.equals("STARTER")).findFirst().orElse(null);
  }

  boolean conflict(Survey s, UUID except, int buffer) {
    for (var i : all.values()) {
      var t = i.survey;
      if (i.id.equals(except)
          || !s.world().equals(t.world())
          || !s.dimension().equals(t.dimension())
          || i.box.gap(new Spec.Box(s.x(), s.z(), s.span())) > buffer) continue;
      var mask = t.shore(buffer);
      int width = t.span() + 2 * buffer;
      for (int p = s.land().nextSetBit(0); p >= 0; p = s.land().nextSetBit(p + 1)) {
        int x = s.x() + p % s.span() - t.x() + buffer, z = s.z() + p / s.span() - t.z() + buffer;
        if (x >= 0 && z >= 0 && x < width && z < width && mask.get(z * width + x)) return true;
      }
    }
    return false;
  }
}
