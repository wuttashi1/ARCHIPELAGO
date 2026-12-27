package arch.client;

import static arch.client.Library.mc;

import arch.*;
import java.nio.file.*;
import java.util.*;

final class Expedition {
  static void prepare(Panel home, Spec base, int count) {
    if (Library.busy || count < 1 || count > 100 || Preview.opening) return;
    Library.busy = true;
    home.go(Panel.Tab.NEW);
    Library.worker.execute(
        () -> {
          List<Spec> result = new ArrayList<>();
          try {
            Files.createDirectories(Library.dir);
            for (int i = 0; i < count; i++) {
              var spec =
                  count == 1
                      ? base
                      : Spec.basic(
                          base.seed() + i,
                          base.size(),
                          base.name() + " " + String.format(Locale.ROOT, "%02d", i + 1));
              Files.writeString(
                  Library.dir.resolve(spec.id() + ".spec"),
                  spec.encode(),
                  StandardOpenOption.CREATE_NEW);
              result.add(spec);
            }
          } catch (Exception e) {
            Library.error(e);
          }
          mc.execute(
              () -> {
                Library.busy = false;
                for (var s : result.reversed())
                  Library.cards.addFirst(new Library.Card(s, null, "26.2 · Tectonic"));
                if (mc.gui.screen() == home && home.tab == Panel.Tab.NEW) {
                  home.go(Panel.Tab.NEW);
                  if (!result.isEmpty()) mc.gui.setScreen(new IslandDeck(home, result));
                  if (result.size() != count) Link.notice = Panel.tr("fileError");
                }
              });
        });
  }

  // At a fixed, cheap resolution, approximate only the deterministic shoreline taper.
  // The terrain itself is unknown until the integrated server has loaded the packs.
  static int[] outline(Spec project) throws java.io.IOException {
    int n = 150;
    byte[] flat = new byte[2 * n * n];
    for (int k = 0; k < n * n; k++) {
      flat[k * 2] = 42;
      flat[k * 2 + 1] = 16;
    }
    var relief = new Relief(Spec.basic(project.seed(), n, project.name()), flat);
    int[] pixels = CoastChart.render(relief.map(new UUID(0, 0), 0, "", 0, 0, 63).chart());
    for (int k = 0; k < pixels.length; k++) {
      int c = pixels[k], x = k % CoastChart.SIZE, y = k / CoastChart.SIZE;
      if ((c >>> 24) == 255 && (c >> 16 & 255) > 70 && (c & 255) < 180) {
        pixels[k] = ((x + y) % 11 < 2) ? 0xff6abbb3 : 0xff377e85;
      }
    }
    return pixels;
  }

  static void cancel() {
    Harvest.pending = null;
  }
}
