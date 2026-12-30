package arch.server;

import java.io.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.TileState;
import org.bukkit.entity.*;
import org.bukkit.util.BlockVector;

/** Server-generated templates only. Never decoded from network packets. */
final class Blueprints {
  static final int LIMIT = 32 * 1024 * 1024;

  record Mob(double x, double y, double z, String snapshot) {}

  record Part(int x, int y, int z, byte[] template, List<Mob> mobs) {}

  final Map<Long, List<Part>> parts = new HashMap<>();
  final Set<UUID> captured = new HashSet<>();
  int bytes, count;

  void add(Part p) throws IOException {
    if ((bytes += p.template.length) > LIMIT || ++count > 4096)
      throw new IOException("Structure budget");
    parts.computeIfAbsent(Rings.Space.key(p.x >> 4, p.z >> 4), k -> new ArrayList<>()).add(p);
  }

  void write(DataOutputStream out) throws IOException {
    out.writeInt(count);
    for (var list : parts.values())
      for (var p : list) {
        out.writeInt(p.x);
        out.writeInt(p.y);
        out.writeInt(p.z);
        out.writeInt(p.template.length);
        out.write(p.template);
        out.writeInt(p.mobs.size());
        for (var m : p.mobs) {
          out.writeDouble(m.x);
          out.writeDouble(m.y);
          out.writeDouble(m.z);
          out.writeUTF(m.snapshot);
        }
      }
  }

  static Blueprints read(DataInputStream in, int n) throws IOException {
    var plan = new Blueprints();
    int count = in.readInt();
    if (count < 0 || count > 4096) throw new IOException("Parts");
    for (int k = 0; k < count; k++) {
      int x = in.readInt(), y = in.readInt(), z = in.readInt(), len = in.readInt();
      if (x < 0 || z < 0 || x >= n || z >= n || y < -64 || y >= 320 || len <= 0 || len > 2_000_000)
        throw new IOException("Part");
      byte[] raw = new byte[len];
      in.readFully(raw);
      int amount = in.readInt();
      if (amount < 0 || amount > 128) throw new IOException("Residents");
      var mobs = new ArrayList<Mob>();
      for (int i = 0; i < amount; i++)
        mobs.add(new Mob(in.readDouble(), in.readDouble(), in.readDouble(), in.readUTF()));
      plan.add(new Part(x, y, z, raw, mobs));
    }
    return plan;
  }

  void capture(World source, int ox, int oz, int x, int y, int z, int w, int h, int d)
      throws IOException {
    var manager = Bukkit.getStructureManager();
    var template = manager.createStructure();
    var from = new Location(source, ox + x, y, oz + z);
    template.fill(from, new BlockVector(w, h, d), false);
    var out = new ByteArrayOutputStream();
    manager.saveStructure(out, template);
    var mobs = new ArrayList<Mob>();
    for (int cx = (ox + x) >> 4; cx <= (ox + x + w - 1) >> 4; cx++)
      for (int cz = (oz + z) >> 4; cz <= (oz + z + d - 1) >> 4; cz++)
        for (Entity e : source.getChunkAt(cx, cz).getEntities()) {
          if (!(e instanceof org.bukkit.entity.Mob
              || e instanceof org.bukkit.entity.minecart.StorageMinecart
              || e instanceof ItemFrame
              || e instanceof ArmorStand)) continue;
          var l = e.getLocation();
          double dx = l.getX() - ox, dz = l.getZ() - oz;
          if (dx < x || dx >= x + w || dz < z || dz >= z + d || l.getY() < y || l.getY() >= y + h)
            continue;
          if (!captured.add(e.getUniqueId())) continue;
          var snap = e.createSnapshot();
          if (snap != null && snap.getAsString() != null)
            mobs.add(new Mob(dx, l.getY(), dz, snap.getAsString()));
        }
    if (mobs.size() > 128) throw new IOException("Resident budget");
    add(new Part(x, y, z, out.toByteArray(), mobs));
  }

  // Called on ChunkPopulateEvent only, after Shelf's cleanup. No physics across unready neighbours.
  void place(Chunk c, int ox, int oz) {
    if (parts.isEmpty()) return;
    var list = parts.get(Rings.Space.key(c.getX() - (ox >> 4), c.getZ() - (oz >> 4)));
    if (list == null) return;
    try {
      var manager = Bukkit.getStructureManager();
      for (var part : list) {
        var template = manager.loadStructure(new ByteArrayInputStream(part.template));
        for (var state : template.getPalettes().getFirst().getBlocks()) {
          int x = ox + part.x + state.getX(),
              y = part.y + state.getY(),
              z = oz + part.z + state.getZ();
          if ((x >> 4) != c.getX() || (z >> 4) != c.getZ())
            throw new IOException("Part crossed chunk");
          var b = c.getBlock(x & 15, y, z & 15);
          if (!b.getBlockData().equals(state.getBlockData())) {
            // CraftChunk's entity list omits pending worldgen tiles. Resolve them
            // against the old block type before replacing the block in a FULL chunk.
            if (!b.getType().isAir()) b.getState();
            b.setBlockData(state.getBlockData(), false);
          }
          if (state instanceof TileState && !state.copy(b.getLocation()).update(true, false))
            throw new IOException("Cannot place block entity at " + x + "," + y + "," + z);
        }
      }
      for (var p : list)
        for (var m : p.mobs) {
          var location = new Location(c.getWorld(), ox + m.x, m.y, oz + m.z);
          if ((location.getBlockX() >> 4) != c.getX() || (location.getBlockZ() >> 4) != c.getZ())
            throw new IOException("Resident position");
          String snapshot = m.snapshot;
          if (snapshot.startsWith("@{")) {
            snapshot =
                snapshot.substring(1, snapshot.length() - 1)
                    + ",Pos:["
                    + location.getX()
                    + "d,"
                    + location.getY()
                    + "d,"
                    + location.getZ()
                    + "d],block_pos:[I;"
                    + location.getBlockX()
                    + ","
                    + location.getBlockY()
                    + ","
                    + location.getBlockZ()
                    + "]}";
          }
          Bukkit.getEntityFactory().createEntitySnapshot(snapshot).createEntity(location);
        }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
