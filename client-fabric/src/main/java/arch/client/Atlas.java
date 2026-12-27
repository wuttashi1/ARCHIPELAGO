package arch.client;

import arch.*;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.screens.TitleScreen;

public class Atlas implements ClientModInitializer {
  public void onInitializeClient() {
    Link.init();
    net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(
        Harvest::serverTick);
    var category =
        net.minecraft.client.KeyMapping.Category.register(
            net.minecraft.resources.Identifier.parse("archipelago:preview"));
    var keys = new net.minecraft.client.KeyMapping[6];
    String[] commands = {"previous", "next", "favorites", "overview", "select", "projects"};
    for (int i = 0; i < keys.length; i++)
      keys[i] =
          net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(
              new net.minecraft.client.KeyMapping(
                  "arch." + commands[i], new int[] {263, 262, 75, 79, 80, 71}[i], category));
    net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register(
        (mc, screen, w, h) -> {
          if (screen instanceof TitleScreen
              || screen instanceof net.minecraft.client.gui.screens.PauseScreen) {
            HarbourUI.attach(screen, w, h);
          } else if (!(screen instanceof Workshop)
              && (Harvest.pending != null || Harvest.returning != null)) {
            net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterExtract(screen)
                .register(
                    (s, g, mx, my, d) -> {
                      if (Harvest.pending == null && Harvest.returning == null) return;
                      String text =
                          Panel.tr(Harvest.returning != null ? "reconnectWait" : "loadingWait");
                      int wide = Math.min(g.guiWidth() - 12, mc.font.width(text) + 22),
                          mid = g.guiWidth() / 2;
                      HarbourUI.panel(g, mid - wide / 2, 7, wide, 21, 0xff427881, 0xff081d2c);
                      g.centeredText(
                          mc.font,
                          mc.font.plainSubstrByWidth(text, wide - 10),
                          mid,
                          14,
                          Charts.TEAL);
                    });
          }
        });
    net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
        net.minecraft.resources.Identifier.parse("archipelago:preview"),
        (g, delta) -> {
          var mc = net.minecraft.client.Minecraft.getInstance();
          if (mc.gui.hud.isHidden() || mc.player == null) return;
          if (Library.preview() && Library.current != null) {
            int n = Library.cards.stream().map(Library.Card::s).toList().indexOf(Library.current);
            g.centeredText(
                mc.font,
                "‹  "
                    + (n + 1)
                    + " / "
                    + Library.cards.size()
                    + "  ›   "
                    + Library.current.name()
                    + "   "
                    + (Library.favorites.contains(Library.current.id()) ? "★" : "☆")
                    + "    "
                    + keys[4].getTranslatedKeyMessage().getString()
                    + " · "
                    + Panel.tr("viewCard")
                    + "   "
                    + keys[5].getTranslatedKeyMessage().getString()
                    + " · "
                    + Panel.tr("projects"),
                g.guiWidth() / 2,
                9,
                0xff85eadb);
          }
          if (Link.online() && Link.trip.size() == 10 && Boolean.parseBoolean(Link.trip.get(5))) {
            g.centeredText(mc.font, Charts.direction(), g.guiWidth() / 2, 9, 0xff85eadb);
          } else if (Link.online()
              && Panel.waypoint != null
              && mc.level.dimension() == net.minecraft.world.level.Level.OVERWORLD) {
            var p = Panel.waypoint;
            g.centeredText(
                mc.font,
                p[0]
                    + "  ·  "
                    + p[1]
                    + "   "
                    + (int) Math.hypot(p[0] - mc.player.getX(), p[1] - mc.player.getZ())
                    + " m",
                g.guiWidth() / 2,
                9,
                0xff85eadb);
          }
        });
    ClientTickEvents.END_CLIENT_TICK.register(
        new ClientTickEvents.EndTick() {
          boolean loaded, marked;

          public void onEndTick(net.minecraft.client.Minecraft mc) {
            if (!loaded && mc.gui.screen() instanceof TitleScreen) {
              loaded = true;
              Library.init();
            }
            Link.tick();
            Harvest.clientTick();
            if (!Link.online()) Panel.waypoint = null;
            if (mc.player != null && Library.preview() && !marked) {
              marked = true;
              var s = Library.current;
              Preview.capture(mc, s);
              Library.current = s;
              var marker =
                  mc.gameDirectory
                      .toPath()
                      .resolve("saves")
                      .resolve(Preview.folder(s))
                      .resolve(".arch-owned");
              Library.worker.execute(
                  () -> {
                    try {
                      if (java.nio.file.Files.exists(marker.getParent()))
                        java.nio.file.Files.writeString(marker, Spec.hash(s.encode()));
                    } catch (Exception e) {
                      Library.error(e);
                    }
                  });
              Library.trim(false);
            }
            if (mc.level == null) marked = false;
            for (int i = 0; i < keys.length; i++)
              while (keys[i].consumeClick()) {
                if (mc.gui.screen() != null || !Library.preview() || Library.current == null)
                  continue;
                var page = new Panel(null);
                switch (i) {
                  case 0, 1 -> {
                    int idx =
                        Library.cards.stream()
                            .map(Library.Card::s)
                            .toList()
                            .indexOf(Library.current);
                    if (Library.cards.size() > 1)
                      Library.open(
                          Library.cards
                              .get(Math.floorMod(idx + (i == 0 ? -1 : 1), Library.cards.size()))
                              .s());
                  }
                  case 2 -> {
                    var id = Library.current.id();
                    if (!Library.favorites.add(id)) Library.favorites.remove(id);
                    Library.save();
                  }
                  case 3 -> page.local("tp @s 0 170 0 0 85");
                  case 4 -> Workshop.openProject(page, Library.current);
                  case 5 -> {
                    mc.gui.setScreen(page);
                    page.deck();
                  }
                }
              }
          }
        });
  }
}
