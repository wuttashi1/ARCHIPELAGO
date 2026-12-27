package arch.client;

import arch.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;

public final class Preview {
  static String folder(Spec s) {
    return "ARCH-VanillaNether-26.2-" + s.id();
  }

  static boolean opening;

  static void open(Minecraft mc, Spec s, Screen back) {
    if (opening) return;
    String id = folder(s);
    Path world = mc.getLevelSource().getBaseDir().resolve(id);
    opening = true;
    Link.notice = Panel.tr("packsWait");
    Library.worker.execute(
        () -> {
          try {
            boolean existing = Files.isRegularFile(world.resolve("level.dat"));
            if (existing) Packs.verify(world);
            else {
              if (Files.exists(world))
                try (var contents = Files.list(world)) {
                  if (contents.anyMatch(
                      p ->
                          !Set.of(".arch-profile", "datapacks")
                              .contains(p.getFileName().toString())))
                    throw new IllegalStateException("Existing world");
                }
              Packs.install(
                  Library.dir.resolve("packs"), world, Boolean.getBoolean("arch.offline"));
            }
            try (var entries = Files.list(world.resolve("datapacks"))) {
              if (entries.anyMatch(p -> !Packs.ids().contains("file/" + p.getFileName())))
                throw new IllegalStateException("Unverified datapack");
            }
            mc.execute(
                () -> {
                  opening = false;
                  Link.notice = "";
                  if (mc.level != null) {
                    mc.level.disconnect(
                        net.minecraft.network.chat.Component.translatable("menu.disconnect"));
                    if (mc.isLocalServer()) mc.disconnectWithSavingScreen();
                    else mc.disconnectWithProgressScreen();
                  }
                  var flow = mc.createWorldOpenFlows();
                  if (existing) {
                    flow.openWorld(id, () -> mc.gui.setScreen(back));
                    return;
                  }
                  var packs = new ArrayList<>(Packs.ids());
                  packs.addFirst("vanilla");
                  var data =
                      new WorldDataConfiguration(
                          new DataPackConfig(packs, List.of()),
                          WorldDataConfiguration.DEFAULT.enabledFeatures());
                  var settings =
                      new LevelSettings(
                          "ARCH / " + s.name(),
                          GameType.SPECTATOR,
                          LevelSettings.DifficultySettings.DEFAULT,
                          true,
                          data);
                  flow.createFreshLevel(
                      id,
                      settings,
                      new WorldOptions(s.seed(), true, false),
                      WorldPresets::createNormalWorldDimensions,
                      back);
                });
          } catch (Exception e) {
            e.printStackTrace();
            mc.execute(
                () -> {
                  opening = false;
                  Link.notice = Panel.tr("packError");
                  if (mc.gui.screen() instanceof Workshop w) w.error(Link.notice);
                  Expedition.cancel();
                });
          }
        });
  }

  static boolean active(Minecraft mc, Spec s) {
    var server = mc.getSingleplayerServer();
    return s != null
        && server != null
        && server.getWorldPath(LevelResource.ROOT).normalize().endsWith(folder(s));
  }

  static void capture(Minecraft mc, Spec s) {
    var server = mc.getSingleplayerServer();
    int cx = mc.player.getBlockX(), cz = mc.player.getBlockZ();
    server.execute(
        () -> {
          if (!server.getPackRepository().getSelectedIds().containsAll(Packs.ids())
              || server.getLevel(Level.NETHER).getMinY() != 0
              || server.getLevel(Level.NETHER).getSeaLevel() != 32) {
            mc.execute(
                () -> {
                  mc.disconnectWithSavingScreen();
                  Link.notice = "Worldgen · incompatible";
                });
            return;
          }
          var level = server.overworld();
          int[] colors = new int[4096];
          int high = -64, dry = 0;
          for (int k = 0; k < 4096; k++) {
            int x = cx + k % 64 - 32, z = cz + k / 64 - 32;
            if (!level.hasChunk(x >> 4, z >> 4)) continue;
            int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            var pos = new BlockPos(x, y, z);
            var state = level.getBlockState(pos);
            colors[k] = 0xff000000 | state.getMapColor(level, pos).col;
            high = Math.max(high, y);
            if (state.getFluidState().isEmpty()) dry++;
          }
          Library.measured(s, new Library.Surface(colors, high, dry * 100 / 4096));
        });
  }
}
