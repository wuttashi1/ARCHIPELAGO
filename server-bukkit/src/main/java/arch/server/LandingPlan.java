package arch.server;

import static arch.Cargo.check;

import arch.*;
import arch.Cargo.*;
import java.io.*;
import java.util.*;
import org.bukkit.*;

/** Validate registry references on the main thread. Geometry and encoding run off-thread. */
final class LandingPlan {
  record Feature(Tile tile, String state) {}

  final List<Feature> features = new ArrayList<>();
  int featureCursor;
  boolean regenerated;
  TickBudget pace;
  final Cargo cargo;
  final Relief base;
  final byte[] raw, foundations;
  final int n;
  final Blueprints plan = new Blueprints();
  final List<CargoTemplate.State> palette = new ArrayList<>();
  final BitSet reserved = new BitSet();
  final Map<Integer, Section> sections = new TreeMap<>();
  final Set<String> validated = new HashSet<>();
  final Map<String, Integer> counts = new HashMap<>();
  int next, structures;
  long work;
  static final Set<String> trials = loadTrials();

  static Set<String> loadTrials() {
    try (var r =
        new BufferedReader(
            new InputStreamReader(LandingPlan.class.getResourceAsStream("/trial-keys.txt")))) {
      return Set.copyOf(r.lines().toList());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static final Set<String> banned =
      Set.of(
          "command_block",
          "chain_command_block",
          "repeating_command_block",
          "structure_block",
          "structure_void",
          "jigsaw",
          "barrier",
          "light",
          "bedrock",
          "end_portal",
          "end_portal_frame",
          "nether_portal",
          "end_gateway",
          "moving_piston",
          "test_instance_block",
          "test_block",
          "dragon_egg",
          "netherite_block",
          "diamond_block",
          "emerald_block",
          "ancient_debris",
          "respawn_anchor",
          "beacon",
          "debug_stick");

  static final class Section {
    final List<Slice> slices = new ArrayList<>();
    final List<Blueprints.Mob> mobs = new ArrayList<>();
    final Map<Integer, Tile> tiles = new HashMap<>();
    final Map<Integer, Short> forced = new HashMap<>();
  }

  record Slice(Box box, int dy) {}

  LandingPlan(Cargo cargo, Relief base, byte[] raw) {
    this.cargo = cargo;
    this.base = base;
    this.raw = raw;
    this.n = base.n;
    foundations = new byte[n * n];
  }

  void loot(String key) throws IOException {
    if (!validated.add(key)) return;
    check(validated.size() <= 1024);
    if (!key.matches(
            "(minecraft|nova_structures):(chests|pots|archaeology|archaelogy|dispensers)/[a-z0-9_./-]+|structory:[a-z0-9_./-]+")
        || key.contains("end_city")
        || key.contains("bastion")
        || key.contains("nether_bridge")
        || key.contains("bonus_chest")) throw new IOException("Loot category");
    if (Bukkit.getLootTable(Objects.requireNonNull(NamespacedKey.fromString(key))) == null)
      throw new IllegalStateException("ARCHIVE_PACK");
  }

  boolean validate() throws IOException {
    long stop = System.nanoTime() + 1_500_000L;
    int end = Math.min(next + 96, cargo.palette.size());
    for (; next < end; next++) {
      if (System.nanoTime() >= stop) return false;
      var text = cargo.palette.get(next);
      var state = new CargoTemplate.State(text);
      if (banned.contains(state.name()) || state.name().contains("command_block"))
        throw new IOException("Forbidden material " + state.name());
      if (!Bukkit.createBlockData(text)
          .getMaterial()
          .getKey()
          .toString()
          .equals("minecraft:" + state.name())) throw new IOException("Material");
      palette.add(state);
    }
    if (next < cargo.palette.size()) return false;
    for (int j = 0; j < 12 && structures < cargo.buildings.size(); j++, structures++) {
      if (System.nanoTime() >= stop) return false;
      var b = cargo.buildings.get(structures);
      if (!b.id().matches("(minecraft|structory|nova_structures):[a-z0-9_./-]+"))
        throw new IllegalStateException("ARCHIVE_PACK");
      if (b.id().startsWith("nova_structures:")
          && Bukkit.getLootTable(NamespacedKey.fromString("nova_structures:chests/food_supply"))
              == null) throw new IllegalStateException("ARCHIVE_PACK");
      for (var t : b.tiles()) {
        if (!t.secondary().isEmpty() && trials.contains(t.key())) {
          check(trials.contains(t.secondary()));
          if (t.key().startsWith("nova_structures:")
              && Bukkit.getLootTable(NamespacedKey.fromString("nova_structures:chests/food_supply"))
                  == null) throw new IllegalStateException("ARCHIVE_PACK");
        } else if (!CargoTemplate.SPAWNS.contains(t.key())) loot(t.key());
      }
    }
    if (structures != cargo.buildings.size()) return false;
    for (int k = 0; k < 256 && featureCursor < features.size(); k++, featureCursor++) {
      var t = features.get(featureCursor).tile();
      if (!trials.contains(t.key()) && !CargoTemplate.SPAWNS.contains(t.key())) loot(t.key());
    }
    return featureCursor == features.size();
  }

  Section section(int x, int z) throws IOException {
    Section s = sections.computeIfAbsent((x >> 4) * 256 + (z >> 4), p -> new Section());
    check(sections.size() <= 4096);
    return s;
  }

  static int local(int x, int y, int z) {
    return ((y + 64) << 8) | ((z & 15) << 4) | (x & 15);
  }

  void foundation(Box b) throws IOException {
    int pad = 26;
    int x1 = Math.max(2, b.x() - pad), x2 = Math.min(n - 3, b.endX() + pad);
    int z1 = Math.max(2, b.z() - pad), z2 = Math.min(n - 3, b.endZ() + pad);
    check((work += (long) (x2 - x1 + 1) * (z2 - z1 + 1)) < 40_000_000);
    for (int z = z1; z <= z2; z++)
      for (int x = x1; x <= x2; x++) {
        int u = Math.clamp(x, b.x(), b.endX()), v = Math.clamp(z, b.z(), b.endZ());
        int i = z * n + x, original = raw[(v * n + u) * 2] & 255;
        if (original < 32) continue;
        int edge = Math.min(Math.min(x, z), Math.min(n - 1 - x, n - 1 - z));
        double dist = Math.hypot(u - x, v - z);
        int top =
            (int)
                Math.round(
                    original
                        + (base.height(i) + 32 - original)
                            * Relief.smooth(Math.max(0, dist - 2) / (pad - 2)));
        top = Math.min(top, Math.max(0, edge - 4) * 4 + 20);
        if (top > (foundations[i] & 255)) foundations[i] = (byte) top;
      }
  }

  int offset(Building b) throws IOException {
    int x = n, z = n, X = 0, Z = 0, y = 320, Y = -64;
    for (var p : b.pieces()) {
      x = Math.min(x, p.x());
      X = Math.max(X, p.endX());
      z = Math.min(z, p.z());
      Z = Math.max(Z, p.endZ());
      y = Math.min(y, p.y());
      Y = Math.max(Y, p.y() + p.h() - 1);
    }
    int u = (x + X) / 2, v = (z + Z) / 2;
    check(Cargo.near(base, u, v));
    int floor = base.height(v * n + u) + 63;
    if (b.id().contains("shipwreck")
        || b.id().contains("ocean_ruin")
        || b.id().endsWith("portal_ocean")) {
      return Math.clamp(floor - y - 2, -63 - y, Math.max(0, 62 - Y));
    }
    if (Y < 62 && floor < 63 && Y > floor - 3) return Math.max(-63 - y, floor - 4 - Y);
    return 0;
  }

  void add(Building b) throws IOException {
    int dy = offset(b);
    for (var p : b.pieces()) {
      check(p.y() + dy >= -63 && p.y() + dy + p.h() <= 320);
      if (p.y() + dy + p.h() > 62) {
        for (int z = Math.max(0, p.z() - 3); z <= Math.min(n - 1, p.endZ() + 3); z++)
          reserved.set(z * n + Math.max(0, p.x() - 3), z * n + Math.min(n, p.endX() + 4));
        foundation(p);
      }
      for (int x = p.x() >> 4; x <= p.endX() >> 4; x++)
        for (int z = p.z() >> 4; z <= p.endZ() >> 4; z++)
          section(16 * x, 16 * z).slices.add(new Slice(p, dy));
    }
    for (var t : b.tiles()) {
      var sec = section(t.x(), t.z());
      int idx = local(t.x(), t.y() + dy, t.z());
      var p =
          b.pieces().stream()
              .filter(a -> a.contains(t.x(), t.y(), t.z()))
              .findFirst()
              .orElseThrow();
      short s = p.blocks()[p.index(t.x(), t.y(), t.z())];
      String type = palette.get(s).name();
      checkTile(type, t);
      check(sec.tiles.putIfAbsent(idx, t) == null);
      sec.forced.put(idx, (short) (s + 1));
    }
    for (var m : b.residents()) {
      var s = section((int) m.x(), (int) m.z());
      if (m.type().endsWith("item_frame") || m.type().equals("minecraft:painting"))
        limit("frames", 12 + n * n / 40000);
      check(s.mobs.size() < 32);
      s.mobs.add(CargoTemplate.mob(m, dy));
    }
  }

  static void checkTile(String type, Tile t) throws IOException {
    String k = t.key();
    switch (type) {
      case "trial_spawner" ->
          check(
              trials.contains(k)
                  && trials.contains(t.secondary())
                  && k.endsWith("/normal")
                  && t.secondary().equals(k.substring(0, k.length() - 6) + "ominous"));
      case "spawner" -> check(CargoTemplate.SPAWNS.contains(k) && t.secondary().isEmpty());
      case "vault" -> {
        boolean ominous = k.equals("minecraft:chests/trial_chambers/reward_ominous");
        check(
            ominous
                || k.equals("minecraft:chests/trial_chambers/reward")
                || k.equals("nova_structures:chests/creeping_crypt/vault_creeping")
                || k.equals("nova_structures:chests/cave_chambers/cave_chamber_dungeon_vault"));
        check(
            t.secondary().equals(ominous ? "minecraft:ominous_trial_key" : "minecraft:trial_key"));
      }
      default -> {
        check(t.secondary().isEmpty());
        String path = k.substring(k.indexOf(':') + 1);
        check(
            switch (type) {
              case "chest", "trapped_chest", "barrel", "hopper" ->
                  path.startsWith("chests/") || k.startsWith("structory:");
              case "dropper", "dispenser" -> path.startsWith("dispensers/");
              case "decorated_pot" -> path.startsWith("pots/");
              case "suspicious_gravel", "suspicious_sand" ->
                  path.startsWith("archaeology/") || path.startsWith("archaelogy/");
              default -> false;
            });
      }
    }
  }

  void limit(String key, int max) throws IOException {
    check(counts.merge(key, 1, Integer::sum) <= max);
  }

  void audit(String name, int y) throws IOException {
    int scale = n * n / 10000;
    if (name.endsWith("_ore")) limit("ores", 640 + scale * 100);
    if (name.endsWith("_shulker_box")
        || name.equals("shulker_box")
        || name.equals("netherite_block")
        || name.equals("heavy_core")
        || name.equals("conduit")) throw new IOException("Restricted block");
    switch (name) {
      case "spawner" -> limit("spawner", 12 + scale * (regenerated ? 4 : 1));
      case "raw_iron_block",
          "gilded_blackstone",
          "lapis_block",
          "coal_block",
          "slime_block",
          "honey_block",
          "sponge",
          "wet_sponge",
          "crying_obsidian",
          "enchanting_table",
          "ender_chest",
          "anvil" ->
          limit("resource", 48 + scale * 4);
      case "trial_spawner", "vault" -> limit("trial", 75 + scale * 3);
      case "chest",
          "trapped_chest",
          "barrel",
          "dispenser",
          "dropper",
          "hopper",
          "decorated_pot",
          "suspicious_gravel",
          "suspicious_sand" ->
          limit("containers", 384 + scale * 20);
      case "diamond_ore",
          "deepslate_diamond_ore",
          "emerald_ore",
          "deepslate_emerald_ore",
          "gold_block",
          "iron_block",
          "raw_gold_block" ->
          limit("rare", 24 + scale * 6);
      case "tnt",
          "sticky_piston",
          "piston",
          "observer",
          "redstone_wire",
          "repeater",
          "comparator",
          "redstone_block",
          "sculk_sensor",
          "sculk_catalyst",
          "sculk_shrieker" ->
          limit("mechanisms", 190 + scale * 10);
      case "lava", "water" -> {
        if (y > 63) limit("fluid", 300 + scale * 60);
      }
      default -> {}
    }
  }

  void placeFeatures(Relief map) throws IOException {
    Map<String, Short> refs = new HashMap<>();
    for (var entry : features) {
      var t = entry.tile();
      int x = t.x(), z = t.z(), i = z * n + x;
      int original = (raw[i * 2] & 255) - 32;
      boolean exact =
          original == map.height(i)
              && Math.min(Math.min(x, z), Math.min(n - 1 - x, n - 1 - z)) >= 6;
      if (!exact && t.y() > Math.min(54, 56 + Math.min(original, map.height(i)))) continue;
      var target = section(x, z);
      int pos = local(x, t.y(), z);
      if (target.tiles.containsKey(pos)
          || target.slices.stream().anyMatch(s -> s.box().contains(x, t.y() - s.dy(), z))) continue;
      check(palette.size() < 32766);
      short ref =
          refs.computeIfAbsent(
              entry.state(),
              text -> {
                palette.add(new CargoTemplate.State(text));
                return (short) palette.size();
              });
      target.tiles.put(pos, t);
      target.forced.put(pos, ref);
    }
  }

  Relief compile() throws IOException {
    for (var b : cargo.buildings) {
      if (pace != null) pace.checkpoint();
      add(b);
    }
    Relief finalMap = new Relief(base.spec, raw, reserved, foundations);
    placeFeatures(finalMap);
    short[] cells = new short[384 * 256];
    int support = palette.size() + 1;
    palette.add(new CargoTemplate.State("stone", ""));
    for (var entry : sections.entrySet()) {
      if (pace != null) pace.checkpoint();
      int x = (entry.getKey() >> 8) * 16, z = (entry.getKey() & 255) * 16;
      var section = entry.getValue();
      Arrays.fill(cells, (short) 0);
      for (var slice : section.slices) {
        var p = slice.box();
        for (int y = p.y(); y < p.y() + p.h(); y++)
          for (int v = Math.max(p.z(), z); v <= Math.min(p.endZ(), z + 15); v++) {
            for (int u = Math.max(x, p.x()); u <= Math.min(x + 15, p.endX()); u++)
              cells[local(u, y + slice.dy(), v)] = (short) (p.blocks()[p.index(u, y, v)] + 1);
          }
      }
      section.forced.forEach((i, s) -> cells[i] = s);
      int ores = 0, devices = 0, storages = 0, spawnBlocks = 0, valuable = 0, blockEntities = 0;
      for (int i = 256; i < cells.length; i++)
        if (cells[i] != 0) {
          String name = palette.get(cells[i] - 1).name();
          audit(name, (i >> 8) - 64);
          if (name.endsWith("_ore")) check(++ores <= 512);
          if (name.endsWith("_sign")
              || name.endsWith("_banner")
              || name.endsWith("_head")
              || name.endsWith("_skull")
              || name.endsWith("_bed")
              || name.equals("decorated_pot")
              || name.startsWith("suspicious_")
              || name.startsWith("sculk_")
              || name.equals("beehive")
              || name.equals("bee_nest")
              || name.equals("jukebox")
              || name.equals("lectern")) check(++blockEntities <= 512);
          switch (name) {
            case "spawner", "trial_spawner", "vault" -> {
              check(section.tiles.containsKey(i));
              check(++spawnBlocks <= 32);
            }
            case "chest",
                "trapped_chest",
                "barrel",
                "hopper",
                "dropper",
                "dispenser",
                "crafter",
                "furnace",
                "blast_furnace",
                "smoker",
                "brewing_stand" ->
                check(++storages <= 96);
            case "tnt",
                "piston",
                "sticky_piston",
                "observer",
                "redstone_wire",
                "repeater",
                "comparator",
                "redstone_block",
                "sculk_sensor" ->
                check(++devices <= 128);
            case "diamond_ore",
                "deepslate_diamond_ore",
                "gold_block",
                "emerald_ore",
                "deepslate_emerald_ore",
                "iron_block",
                "raw_gold_block" ->
                check(++valuable <= 48);
            default -> {}
          }
          if (name.endsWith("rail")
              || name.startsWith("suspicious_")
              || name.equals("gravel")
              || name.equals("sand")) {
            int below = cells[i - 256];
            if (below == 0
                || Set.of(
                        "air",
                        "cave_air",
                        "water",
                        "lava",
                        "glow_lichen",
                        "bubble_column",
                        "amethyst_cluster")
                    .contains(palette.get(below - 1).name())) cells[i - 256] = (short) support;
          }
        }
      // Unshifted blocks in the copied strata already exist at FULL. Avoid reconstructing
      // thousands of identical Bukkit BlockStates on the server thread. Keep all tile
      // metadata, foundation supports, coastal changes and any vertically shifted parts.
      if (regenerated && section.slices.stream().allMatch(slice -> slice.dy() == 0)) {
        int keep = -1;
        short first = 0;
        boolean any = false;
        for (int p = 0; p < 256; p++) {
          int u = x + (p & 15), v = z + (p >> 4);
          if (u >= n || v >= n) continue;
          int column = v * n + u, h = (raw[column * 2] & 255) - 32;
          boolean exact =
              finalMap.height(column) == h
                  && Math.min(Math.min(u, v), Math.min(n - 1 - u, n - 1 - v)) >= 6;
          int ceiling = exact ? 319 : Math.min(54, 56 + Math.min(finalMap.height(column), h));
          for (int k = p; k < cells.length; k += 256) {
            if (cells[k] == 0) continue;
            if ((k >> 8) - 64 > ceiling || cells[k] == support || section.tiles.containsKey(k)) {
              any = true;
              continue;
            }
            keep = k;
            first = cells[k];
            cells[k] = 0;
          }
        }
        if (!any) {
          if (section.mobs.isEmpty()) continue;
          check(keep >= 0);
          cells[keep] = first;
        }
      }
      plan.add(CargoTemplate.make(x, z, cells, palette, section.tiles, section.mobs));
    }
    return finalMap;
  }
}
