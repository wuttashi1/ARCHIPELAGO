package arch.client;

import static arch.Relief.*;
import static arch.client.Library.mc;

import arch.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;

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
      SurveySample.capture(c, x, z, n, raw);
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
}
