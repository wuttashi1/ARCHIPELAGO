package arch.client;

import static arch.Relief.*;
import static arch.client.Library.mc;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads FULL chunks exclusively on the integrated server, keeping requests bounded. */
final class Harvest {
  static volatile Harvest active;
  static Spec pending;
  static Spec returning;
  static long delay;
  final Spec spec;
  final int x, z, n, firstX, firstZ, width, total;
  final byte[] raw;
  int cursor;
  volatile int done;
  volatile boolean saving;
  final List<CompletableFuture<ChunkResult<ChunkAccess>>> pendingChunks = new ArrayList<>();

  Harvest(Spec s, int cx, int cz) {
    spec = s;
    n = s.size();
    x = cx - n / 2;
    z = cz - n / 2;
    firstX = x >> 4;
    firstZ = z >> 4;
    width = ((x + n - 1) >> 4) - firstX + 1;
    total = width * (((z + n - 1) >> 4) - firstZ + 1);
    raw = new byte[Relief.bytes(n)];
  }

  static Path file(Spec s) {
    return Library.dir.resolve(s.id() + ".relief");
  }

  static void launch(Spec s) {
    pending = s;
    delay = 0;
    Library.open(s);
  }

  static void begin(Spec s) {
    if (!Library.preview() || !s.equals(Library.current) || mc.player == null) return;
    active = new Harvest(s, mc.player.getBlockX(), mc.player.getBlockZ());
    mc.gui.setScreen(new Workshop(new Panel(null), s));
  }

  static void clientTick() {
    if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.DisconnectedScreen) {
      pending = returning = null;
    }
    if (active != null && (!Library.preview() || mc.player == null)) active = null;
    if (pending != null
        && !Preview.opening
        && Library.preview()
        && pending.equals(Library.current)
        && mc.player != null
        && (mc.gui.screen() == null
            || mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen)
        && ++delay > 12) {
      Spec s = pending;
      pending = null;
      begin(s);
    }
    if (returning != null && Link.online() && mc.player != null && mc.gui.screen() == null) {
      Spec s = returning;
      returning = null;
      if (Link.landing) Workshop.openProject(new Panel(null), s);
    }
  }

  static void serverTick(MinecraftServer server) {
    Harvest h = active;
    if (h == null || h.saving) return;
    try {
      h.tick(server);
    } catch (Exception e) {
      h.error(e);
    }
  }

  void tick(MinecraftServer server) throws Exception {
    if (!server
            .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .normalize()
            .endsWith(Preview.folder(spec))
        || server.overworld().getSeed() != spec.seed()
        || !server.getPackRepository().getSelectedIds().stream()
            .filter(Packs.ids()::contains)
            .toList()
            .equals(Packs.ids())) throw new IOException("Worldgen profile");
    var chunks = server.overworld().getChunkSource();
    for (var it = pendingChunks.iterator(); it.hasNext(); ) {
      var f = it.next();
      if (!f.isDone()) continue;
      var c = f.join().orElse(null);
      if (c == null) throw new IOException("Chunk unavailable");
      capture(c);
      done++;
      it.remove();
    }
    while (cursor < total && pendingChunks.size() < 6) {
      int k = cursor++;
      pendingChunks.add(
          chunks.getChunkFuture(firstX + k % width, firstZ + k / width, ChunkStatus.FULL, true));
    }
    if (done == total) {
      saving = true;
      Library.worker.execute(
          () -> {
            try {
              var output = new Relief(spec, raw);
              byte[] data = Relief.pack(raw);
              if (active != this) return;
              Files.createDirectories(Library.dir);
              var tmp = Files.createTempFile(Library.dir, "tile-", ".tmp");
              try (var f = new DataOutputStream(Files.newOutputStream(tmp))) {
                f.writeUTF(Packs.PROFILE.fingerprint());
                f.writeUTF(spec.encode());
                f.writeInt(x);
                f.writeInt(z);
                f.write(data);
              }
              Files.move(
                  tmp,
                  file(spec),
                  StandardCopyOption.REPLACE_EXISTING,
                  StandardCopyOption.ATOMIC_MOVE);
              System.out.println(
                  "ARCH SURFACE "
                      + n
                      + " area "
                      + output.area
                      + " chunks "
                      + total
                      + " bytes "
                      + data.length
                      + " packs "
                      + Packs.ids());
              mc.execute(
                  () -> {
                    if (active != this) return;
                    active = null;
                    if (mc.gui.screen() instanceof Workshop w)
                      w.ready(output, data, new Relief.Origin(x, z));
                  });
            } catch (Exception e) {
              error(e);
            }
          });
    }
  }

  void error(Exception e) {
    e.printStackTrace();
    mc.execute(
        () -> {
          if (active != this) return;
          active = null;

          Expedition.cancel();
          if (mc.gui.screen() instanceof Workshop w)
            w.error(
                "TOO_WET".equals(e.getMessage()) ? Panel.tr("tooWet") : Panel.tr("readFailure"));
        });
  }

  record Saved(Relief.Origin origin, byte[] data) {}

  static byte[] read(Spec s) throws IOException {
    return saved(s).data();
  }

  static Saved saved(Spec s) throws IOException {
    try (var f = new DataInputStream(Files.newInputStream(file(s)))) {
      if (!f.readUTF().equals(Packs.PROFILE.fingerprint()) || !f.readUTF().equals(s.encode()))
        throw new IOException("Worldgen profile");
      return new Saved(
          new Relief.Origin(f.readInt(), f.readInt()), f.readNBytes(bound(s.size()) + 1));
    }
  }

  void capture(ChunkAccess c) {
    var pos = new BlockPos.MutableBlockPos();
    int x0 = c.getPos().getMinBlockX(), z0 = c.getPos().getMinBlockZ();
    for (int pz = Math.max(z0, z); pz < Math.min(z0 + 16, z + n); pz++)
      for (int px = Math.max(x0, x); px < Math.min(x0 + 16, x + n); px++) {
        int y = c.getHeight(Heightmap.Types.OCEAN_FLOOR, px & 15, pz & 15);
        int mat = GRASS, tree = 0;
        for (; y > 31; y--) {
          var b = c.getBlockState(pos.set(px, y, pz));
          if (b.is(BlockTags.LOGS)) {
            tree =
                b.is(Blocks.SPRUCE_LOG)
                    ? SPRUCE
                    : b.is(Blocks.BIRCH_LOG)
                        ? BIRCH
                        : b.is(Blocks.JUNGLE_LOG)
                            ? JUNGLE
                            : b.is(Blocks.ACACIA_LOG)
                                ? ACACIA
                                : b.is(Blocks.CHERRY_LOG) ? CHERRY : OAK;
            continue;
          }
          if (b.is(BlockTags.LEAVES) || b.isAir() || !b.getFluidState().isEmpty()) continue;
          if (b.is(Blocks.SAND) || b.is(Blocks.SANDSTONE)) mat = SAND;
          else if (b.is(Blocks.STONE)
              || b.is(Blocks.ANDESITE)
              || b.is(Blocks.GRANITE)
              || b.is(Blocks.DIORITE)) mat = STONE;
          else if (b.is(Blocks.GRAVEL)) mat = GRAVEL;
          else if (b.is(Blocks.RED_SAND) || b.is(Blocks.TERRACOTTA)) mat = RED;
          else if (b.is(Blocks.SNOW_BLOCK) || b.is(Blocks.SNOW) || b.is(Blocks.POWDER_SNOW))
            mat = SNOW;
          else if (b.is(Blocks.DIRT) || b.is(Blocks.PODZOL) || b.is(Blocks.COARSE_DIRT)) mat = DIRT;
          else if (!b.is(Blocks.GRASS_BLOCK) && !b.is(Blocks.MYCELIUM) && !b.is(Blocks.MOSS_BLOCK))
            continue;
          break;
        }
        int i = ((pz - z) * n + px - x) * 2;
        String id =
            c.getNoiseBiome(px >> 2, y >> 2, pz >> 2)
                .unwrapKey()
                .orElseThrow()
                .identifier()
                .getPath();
        raw[i] = (byte) (Math.clamp(y, 31, 263) - 31);
        raw[i + 1] = (byte) (tree != 0 && y >= 65 ? tree : mat);
        // One surface sample per Minecraft biome cell. A single writer even across chunk seams.
        if (((pz - z) & 3) == 0 && ((px - x) & 3) == 0)
          raw[2 * n * n + biomeIndex(n, i / 2)] = (byte) biome(id);
      }
  }
}
