package arch.server;

import static arch.Cargo.check;

import arch.Cargo;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Writes server-owned structure templates. Never parse client-provided NBT/SNBT. */
final class CargoTemplate {
  record State(String name, String properties) {
    State(String text) {
      this(
          text.split("\\[", 2)[0].substring(10),
          text.contains("[") ? text.substring(text.indexOf('[') + 1, text.length() - 1) : "");
    }

    void write(DataOutputStream d) throws IOException {
      text(d, "Name", "minecraft:" + name);
      if (!properties.isEmpty()) {
        tag(d, 10, "Properties");
        for (String p : properties.split(",")) {
          var pair = p.split("=");
          text(d, pair[0], pair[1]);
        }
        d.writeByte(0);
      }
      d.writeByte(0);
    }
  }

  static void tag(DataOutputStream d, int type, String name) throws IOException {
    d.writeByte(type);
    d.writeUTF(name);
  }

  static void text(DataOutputStream d, String name, String value) throws IOException {
    tag(d, 8, name);
    d.writeUTF(value);
  }

  static void list(DataOutputStream d, String name, int type, int size) throws IOException {
    tag(d, 9, name);
    d.writeByte(type);
    d.writeInt(size);
  }

  static void vector(DataOutputStream d, String key, int x, int y, int z) throws IOException {
    list(d, key, 3, 3);
    d.writeInt(x);
    d.writeInt(y);
    d.writeInt(z);
  }

  static final Set<String> SPAWNS =
      Set.of(
          "minecraft:creeper",
          "minecraft:skeleton",
          "minecraft:zombie",
          "minecraft:spider",
          "minecraft:cave_spider",
          "minecraft:silverfish",
          "minecraft:drowned",
          "minecraft:husk",
          "minecraft:stray",
          "minecraft:bogged");

  static void tile(DataOutputStream d, State state, Cargo.Tile t) throws IOException {
    String id =
        switch (state.name) {
          case "chest",
              "barrel",
              "trapped_chest",
              "decorated_pot",
              "dispenser",
              "dropper",
              "hopper",
              "vault",
              "trial_spawner" ->
              state.name;
          case "suspicious_gravel", "suspicious_sand" -> "brushable_block";
          case "spawner" -> "mob_spawner";
          default -> throw new IOException("Unexpected tile " + state.name);
        };
    tag(d, 10, "nbt");
    text(d, "id", "minecraft:" + id);
    switch (id) {
      case "mob_spawner" -> {
        check(SPAWNS.contains(t.key()));
        tag(d, 10, "SpawnData");
        tag(d, 10, "entity");
        text(d, "id", t.key());
        d.writeShort(0);
        tag(d, 2, "Delay");
        d.writeShort(20);
      }
      case "trial_spawner" -> {
        check(
            t.key().endsWith("/normal")
                && t.secondary().equals(t.key().substring(0, t.key().length() - 6) + "ominous"));
        text(d, "normal_config", t.key());
        text(d, "ominous_config", t.secondary());
      }
      case "vault" -> {
        check(Set.of("minecraft:trial_key", "minecraft:ominous_trial_key").contains(t.secondary()));
        tag(d, 10, "config");
        text(d, "loot_table", t.key());
        tag(d, 10, "key_item");
        text(d, "id", t.secondary());
        tag(d, 3, "count");
        d.writeInt(1);
        if (t.key().startsWith("nova_structures:")) {
          boolean cave =
              t.key().equals("nova_structures:chests/cave_chambers/cave_chamber_dungeon_vault");
          check(cave || t.key().equals("nova_structures:chests/creeping_crypt/vault_creeping"));
          tag(d, 10, "components");
          tag(d, 10, "minecraft:item_name");
          text(d, "translate", cave ? "item.dnt.cave_chamber_key" : "item.dnt.creeper_key");
          text(d, "fallback", cave ? "Cave Chamber Key" : "Creeping Key");
          d.writeByte(0);
          tag(d, 10, "minecraft:custom_model_data");
          list(d, "floats", 5, 1);
          d.writeFloat(cave ? 724 : 712);
          d.writeShort(0);
        }
        d.writeShort(0);
      }
      default -> {
        text(d, "LootTable", t.key());
        tag(d, 4, "LootTableSeed");
        d.writeLong(t.seed());
      }
    }
    d.writeByte(0);
  }

  static Blueprints.Mob mob(Cargo.Resident m, int shift) throws IOException {
    check(Cargo.MOBS.contains(m.type()));
    var s = new StringBuilder("{id:\"").append(m.type()).append('"');
    if (m.type().endsWith("item_frame") || m.type().equals("minecraft:painting")) {
      // This marker is generated here and resolved only after the server allocates the site.
      int facing = (int) m.seed() & 7;
      check(m.seed() >= 0 && m.seed() < 64);
      if (m.type().endsWith("item_frame")) {
        check(facing <= 5);
        s.append(",Facing:")
            .append(facing)
            .append("b,ItemRotation:")
            .append(m.seed() >> 3)
            .append("b");
        if (Set.of(
                "minecraft:golden_apple",
                "minecraft:cooked_porkchop",
                "minecraft:bread",
                "minecraft:apple",
                "minecraft:clock",
                "minecraft:compass",
                "minecraft:feather",
                "minecraft:book",
                "minecraft:paper")
            .contains(m.variant()))
          s.append(",Item:{id:\"").append(m.variant()).append("\",count:1}");
      } else {
        check(facing <= 3 && m.variant().matches("minecraft:[a-z0-9_]{1,48}"));
        s.append(",facing:").append(facing).append("b,variant:\"").append(m.variant()).append("\"");
      }
      s.insert(0, "@");
    }
    if (m.type().equals("minecraft:chest_minecart") && !m.variant().isEmpty()) {
      check(m.variant().equals("minecraft:chests/abandoned_mineshaft"));
      s.append(",LootTable:\"minecraft:chests/abandoned_mineshaft\",LootTableSeed:")
          .append(m.seed())
          .append("L");
    }
    if (m.type().equals("minecraft:villager")
        && m.variant()
            .matches(
                "minecraft:(none|nitwit|weaponsmith|toolsmith|armorer|mason|butcher|cartographer|cleric|farmer|fisherman|fletcher|leatherworker|librarian|shepherd)"))
      s.append(",VillagerData:{profession:\"")
          .append(m.variant())
          .append("\",type:\"minecraft:plains\",level:1}");
    return new Blueprints.Mob(m.x(), m.y() + shift, m.z(), s.append('}').toString());
  }

  static Blueprints.Part make(
      int x,
      int z,
      short[] indices,
      List<State> pool,
      Map<Integer, Cargo.Tile> tiles,
      List<Blueprints.Mob> mobs)
      throws IOException {
    int[] refs = new int[pool.size()];
    int size = 0;
    List<State> palette = new ArrayList<>();
    for (short v : indices)
      if (v > 0) {
        size++;
        if (refs[v - 1] == 0) {
          palette.add(pool.get(v - 1));
          refs[v - 1] = palette.size();
        }
      }
    check(size > 0 && mobs.size() <= 128);
    var bytes = new ByteArrayOutputStream();
    try (var d = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(bytes)))) {
      tag(d, 10, "");
      vector(d, "size", 16, 384, 16);
      tag(d, 3, "DataVersion");
      d.writeInt(4903);
      list(d, "blocks", 10, size);
      for (int i = 0; i < indices.length; i++) {
        int p = indices[i] - 1;
        if (p < 0) continue;
        tag(d, 3, "state");
        d.writeInt(refs[p] - 1);
        vector(d, "pos", i & 15, i >> 8, (i >> 4) & 15);
        if (!tiles.isEmpty()) {
          Cargo.Tile t = tiles.get(i);
          if (t != null) tile(d, pool.get(p), t);
        }
        d.writeByte(0);
      }
      list(d, "palette", 10, palette.size());
      for (var s : palette) s.write(d);
      list(d, "entities", 10, 0);
      d.writeByte(0);
    }
    check(bytes.size() <= 2000000);
    return new Blueprints.Part(x, -64, z, bytes.toByteArray(), mobs);
  }
}
