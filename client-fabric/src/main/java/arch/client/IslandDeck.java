package arch.client;

import static arch.client.Library.mc;
import static arch.client.Panel.tr;

import arch.*;
import com.mojang.blaze3d.platform.NativeImage;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Atlas cards use the exact same coast mask as the upload. Only visible charts have textures. */
final class IslandDeck extends Screen {
  final Panel parent;
  final List<Spec> projects;
  boolean moving;
  String note = "";
  ProjectBin.Entry last;
  int lastIndex;
  final Map<UUID, Print> prints = new HashMap<>();
  final Set<UUID> loading = new HashSet<>();

  record Print(Identifier id, int area, int bottom, int peak) {}

  int current, cols, left, top, span, wide, tall, header, first;
  long slide;
  int direction;
  HarbourUI primary;

  static Identifier upload(UUID id, int[] pixels) {
    var key = Identifier.parse("archipelago:chart/" + id);
    int n = ChartArt.SIZE;
    NativeImage image = new NativeImage(n, n, false);
    for (int k = 0; k < pixels.length; k++) image.setPixel(k % n, k / n, pixels[k]);
    mc.getTextureManager().register(key, new DynamicTexture(() -> "Island chart", image));
    return key;
  }

  IslandDeck(Panel parent, List<Spec> batch) {
    super(Component.literal(tr("atlas")));
    this.parent = parent;
    projects =
        new ArrayList<>(
            batch.isEmpty() ? Library.cards.stream().map(Library.Card::s).toList() : batch);
  }

  public void onClose() {
    if (!moving) mc.gui.setScreen(parent);
  }

  public boolean isPauseScreen() {
    return false;
  }

  public void removed() {
    for (var p : prints.values()) mc.getTextureManager().release(p.id);
    prints.clear();
    loading.clear();
  }

  boolean visible(Spec s) {
    return projects.subList(first, Math.min(first + cols, projects.size())).contains(s);
  }

  void load(Spec s) {
    if (prints.containsKey(s.id()) || !loading.add(s.id())) return;
    Library.worker.execute(
        () -> {
          try {
            if (!Files.isRegularFile(Harvest.file(s))) {
              int[] sketch = Expedition.outline(s);
              mc.execute(
                  () -> {
                    loading.remove(s.id());
                    if (mc.gui.screen() == this && visible(s) && !prints.containsKey(s.id()))
                      prints.put(s.id(), new Print(upload(s.id(), sketch), 0, 0, 0));
                  });
              return;
            }
            var data = new Relief(s, Relief.unpack(s.size(), Harvest.read(s)));
            int[] pixels = ChartArt.render(data.map(new UUID(0, 0), 0, "", 0, 0, 63).chart());
            int area = data.area, lo = 63 + data.minY, hi = 63 + data.maxY;
            mc.execute(
                () -> {
                  loading.remove(s.id());
                  if (mc.gui.screen() != this || !visible(s) || prints.containsKey(s.id())) return;
                  prints.put(s.id(), new Print(upload(s.id(), pixels), area, lo, hi));
                  if (projects.get(current).equals(s)) primary.active = true;
                });
          } catch (Exception e) {
            mc.execute(
                () -> {
                  loading.remove(s.id());
                  note = tr("readFailure");
                });
          }
        });
  }

  void pick(int next) {
    if (moving || projects.isEmpty()) return;
    note = "";
    direction = Integer.compare(next, current);
    current = Math.floorMod(next, projects.size());
    if (current < first || current >= first + cols) slide = System.nanoTime();
    rebuildWidgets();
  }

  public boolean mouseScrolled(double x, double y, double dx, double dy) {
    if ((dx != 0 || dy != 0) && projects.size() > 1) {
      pick(current + ((dy == 0 ? dx : dy) > 0 ? -1 : 1));
      return true;
    }
    return false;
  }

  HarbourUI button(int x, int y, int w, String text, boolean main, Runnable r) {
    return addRenderableWidget(new HarbourUI(x, y, w, 20, text, "", main, r));
  }

  void remove(Spec s) {
    if (moving) return;
    if (Preview.active(mc, s)
        || Preview.opening
        || Harvest.active != null
        || Harvest.pending != null) {
      note = tr("closeWorld");
      return;
    }
    mc.gui.setScreen(
        new HarbourConfirm(
            ok -> {
              mc.gui.setScreen(this);
              if (!ok || Preview.active(mc, s)) return;
              moving = true;
              note = tr("moving");
              rebuildWidgets();
              boolean fav = Library.favorites.contains(s.id()),
                  cmp = Library.compare.contains(s.id());
              var saves = mc.getLevelSource().getBaseDir();
              Library.worker.execute(
                  () -> {
                    try {
                      var item = ProjectBin.move(Library.dir, saves, s, fav, cmp);
                      mc.execute(
                          () -> {
                            last = item;
                            lastIndex = projects.indexOf(s);
                            projects.remove(s);
                            Library.cards.removeIf(c -> c.s().equals(s));
                            Library.favorites.remove(s.id());
                            Library.compare.remove(s.id());
                            if (s.equals(Library.current)) Library.current = null;
                            current = Math.clamp(current, 0, Math.max(0, projects.size() - 1));
                            moved("deleted");
                          });
                    } catch (Exception e) {
                      mc.execute(() -> moved("deleteError"));
                    }
                  });
            },
            Component.literal(tr("delete") + " · " + s.name() + "?"),
            Component.literal(tr("deleteHint")),
            tr("toTrash")));
  }

  void undo() {
    if (moving || last == null) return;
    var item = last;
    moving = true;
    note = tr("restoring");
    rebuildWidgets();
    Library.worker.execute(
        () -> {
          try {
            ProjectBin.transfer(item, true);
            var card = Library.sample(item.spec());
            mc.execute(
                () -> {
                  current = Math.min(lastIndex, projects.size());
                  projects.add(current, item.spec());
                  Library.cards.addFirst(card);
                  if (item.favorite()) Library.favorites.add(item.spec().id());
                  if (item.compared()) Library.compare.add(item.spec().id());
                  last = null;
                  moved("restored");
                });
          } catch (Exception e) {
            mc.execute(() -> moved("deleteError"));
          }
        });
  }

  void moved(String key) {
    moving = false;
    note = tr(key);
    Library.save();
    if (mc.gui.screen() == this) rebuildWidgets();
  }

  protected void init() {
    cols = width >= 440 ? 3 : width >= 365 ? 2 : 1;
    wide = Math.min(202, (width - 32 - (cols - 1) * 8) / cols);
    span = cols == 1 ? Math.min(width - 20, 336) : (wide + 8) * cols - 8;
    header = height >= 300 ? 44 : 24;
    tall = Math.min(height - header - 66, wide + 64);
    left = (width - span) / 2;
    top = (height - tall - header - 54) / 2;
    first = current / cols * cols;
    prints
        .entrySet()
        .removeIf(
            entry -> {
              if (projects.subList(first, Math.min(projects.size(), first + cols)).stream()
                  .anyMatch(s -> s.id().equals(entry.getKey()))) return false;
              mc.getTextureManager().release(entry.getValue().id);
              return true;
            });
    int y = top + header + 6, foot = y + tall + 5;
    if (moving) return;
    int count = Math.min(cols, projects.size() - first);
    for (int i = 0; i < count; i++) {
      int index = i + first;
      Spec s = projects.get(index);
      load(s);
      addRenderableWidget(
          new Card(index, left + (span - count * (wide + 8) + 8) / 2 + i * (wide + 8), y, s));
    }
    int slots = last == null ? 3 : 4;
    int unit = (span - 3 * (slots - 1)) / slots;
    button(left, foot + 24, unit, tr("back"), false, this::onClose);
    button(
        left + unit + 3,
        foot + 24,
        unit,
        tr("files"),
        false,
        () -> {
          mc.gui.setScreen(parent);
          parent.q = "";
          parent.starred = false;
          parent.idx = 0;
          parent.go(Panel.Tab.GALLERY);
        });
    if (last != null) button(left + 2 * (unit + 3), foot + 24, unit, tr("undo"), false, this::undo);
    if (!projects.isEmpty()) {
      var target = projects.get(current);
      button(left + span - unit, foot + 24, unit, tr("delete"), false, () -> remove(target));
    }
    if (projects.isEmpty()) {
      button(
          left,
          foot,
          span,
          tr("workshop"),
          true,
          () -> {
            mc.gui.setScreen(parent);
            parent.go(Panel.Tab.NEW);
          });
      return;
    }
    var selected = projects.get(current);
    button(left, foot, 23, "‹", false, () -> pick(current - 1)).active = projects.size() > 1;
    button(left + span - 23, foot, 23, "›", false, () -> pick(current + 1)).active =
        projects.size() > 1;
    boolean draft = !Files.isRegularFile(Harvest.file(selected));
    int w = (span - 86) / 2;
    if (!draft)
      button(
          left + 27,
          foot,
          w,
          tr("explore"),
          false,
          () -> {
            if (Library.preview() && selected.equals(Library.current)) {
              mc.gui.setScreen(null);
              return;
            }
            mc.gui.setScreen(
                new HarbourConfirm(
                    ok -> {
                      mc.gui.setScreen(this);
                      if (ok) Library.open(selected);
                    },
                    Component.literal(selected.name()),
                    Component.literal(
                        (mc.getCurrentServer() == null ? "" : tr("disconnect") + " ")
                            + tr("openPreview"))));
          });
    button(
        draft ? left + 27 : left + 31 + w,
        foot,
        24,
        Library.favorites.contains(selected.id()) ? "★" : "☆",
        false,
        () -> {
          if (!Library.favorites.add(selected.id())) Library.favorites.remove(selected.id());
          Library.save();
          rebuildWidgets();
        });

    primary =
        button(
            draft ? left + 55 : left + 59 + w,
            foot,
            draft ? span - 82 : w,
            draft
                ? tr("generateOne")
                : Link.online() || Library.back != null ? tr("toServer") : tr("select"),
            true,
            () -> {
              if (draft) new Workshop(this, selected).openWorld(selected);
              else Workshop.openProject(this, selected);
            });
    primary.active =
        draft || (prints.containsKey(selected.id()) && prints.get(selected.id()).area > 0);
  }

  final class Card extends Button {
    final int index;
    final Spec spec;

    Card(int index, int x, int y, Spec spec) {
      super(x, y, wide, tall, Component.literal(spec.name()), b -> pick(index), DEFAULT_NARRATION);
      this.index = index;
      this.spec = spec;
    }

    protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
      boolean hot = isHoveredOrFocused(), selected = index == current;
      int shift =
          (int)
              (direction
                  * 12
                  * Math.pow(Math.max(0, 1 - (System.nanoTime() - slide) / 180000000.), 3));
      int x = getX() + shift, y = getY(), w = getWidth(), h = getHeight(), mid = x + w / 2;
      int edge = selected ? 0xff79edd1 : hot ? 0xffffce80 : 0xff355565;
      int caption = h >= 186 ? 53 : 38, water = h - caption;
      HarbourUI.panel(g, x, y + 2, w, h, 0xff03101d, 0xff03101d);
      HarbourUI.panel(g, x, y, w, h, edge, selected ? 0xff123649 : 0xff0e2638);
      g.fillGradient(x + 2, y + 2, x + w - 2, y + water, 0xff0d4359, 0xff092c43);
      for (int a = mid % 18 + x - x % 18; a < x + w - 4; a += 18)
        if (a > x + 3) g.fill(a, y + 3, a + 1, y + water, 0x1846cbd6);
      for (int b = y + 14; b < y + water; b += 18) g.fill(x + 3, b, x + w - 3, b + 1, 0x1846cbd6);
      var p = prints.get(spec.id());
      if (p != null) {
        int n = Math.min(w - 6, water - 5);
        g.blit(
            p.id,
            mid - n / 2,
            y + (water - n) / 2,
            mid - n / 2 + n,
            y + (water - n) / 2 + n,
            0,
            1,
            0,
            1);
      } else
        g.centeredText(
            mc.font,
            loading.contains(spec.id()) ? tr("loading") : tr("outline"),
            mid,
            y + water / 2,
            Charts.DIM);
      g.fill(x + 6, y + 6, x + 29, y + 20, 0xcb061827);
      g.text(
          mc.font,
          String.format(Locale.ROOT, "%02d", index + 1),
          x + 10,
          y + 9,
          Charts.GOLD,
          false);
      if (Library.favorites.contains(spec.id()))
        g.text(mc.font, "★", x + w - 16, y + 9, Charts.GOLD);
      if (selected) {
        g.fill(x + 2, y + 2, x + w - 2, y + 4, edge);
        g.fill(x + 2, y + water - 1, x + w - 2, y + water, edge);
      }
      String scale = spec.size() + " × " + spec.size();
      g.text(
          mc.font,
          mc.font.plainSubstrByWidth(spec.name(), w - 18),
          x + 9,
          y + water + 7,
          selected ? 0xffacffdf : 0xfff1f5ea);
      g.text(mc.font, scale, x + 9, y + water + 21, 0xff8fc4d1, false);
      if (p != null && p.area == 0) {
        String tag = tr("outline");
        g.text(mc.font, tag, x + w - 9 - mc.font.width(tag), y + water + 21, Charts.GOLD, false);
        if (caption > 40)
          g.text(
              mc.font,
              mc.font.plainSubstrByWidth(tr("approx"), w - 16),
              x + 9,
              y + water + 35,
              0xffafc9ce,
              false);
      } else if (p != null) {
        String share = (p.area * 100L / spec.size() / spec.size()) + "%";
        g.text(
            mc.font, share, x + w - 9 - mc.font.width(share), y + water + 21, Charts.GOLD, false);
        if (caption > 40)
          g.text(
              mc.font,
              mc.font.plainSubstrByWidth(p.area + " m²   ·   Y " + p.bottom + "–" + p.peak, w - 16),
              x + 9,
              y + water + 35,
              0xffafc9ce,
              false);
      }
    }
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    HarbourUI.backdrop(g, width, height);
    String title =
        projects.isEmpty()
            ? tr("atlas")
            : tr("atlas") + "    " + (current + 1) + " / " + projects.size();
    HarbourUI.mast(
        g,
        left,
        top,
        span,
        header,
        font.plainSubstrByWidth(note.isEmpty() ? title : note, span - 24));
    if (projects.isEmpty() || moving)
      g.centeredText(font, moving ? note : tr("emptyProjects"), width / 2, height / 2, Charts.DIM);
    super.extractRenderState(g, mx, my, delta);
  }
}
