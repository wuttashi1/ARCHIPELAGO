package arch.client;

import static arch.client.Library.mc;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class HarbourUI extends Button {
  static final Identifier ISLAND = Identifier.parse("archipelago:textures/gui/island.png");
  static final Identifier SCENE = Identifier.parse("archipelago:textures/gui/harbour.png");
  final Identifier icon;
  final boolean primary, launcher;

  HarbourUI(int x, int y, int w, int h, String title, String item, boolean main, Runnable action) {
    super(x, y, w, h, Component.literal(title), b -> action.run(), DEFAULT_NARRATION);
    primary = main;
    launcher = item == null;
    // Title screens have no world-bound item components in 26.2.
    icon =
        launcher
            ? ISLAND
            : item.isEmpty() ? null : Identifier.parse("minecraft:textures/item/" + item + ".png");
    if (launcher || mc.font.width(title) > w - (icon == null ? 8 : 30))
      setTooltip(Tooltip.create(getMessage()));
  }

  static void attach(Screen screen, int width, int height) {
    var widgets = net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen);
    if (widgets.stream().anyMatch(HarbourUI.class::isInstance)) return;
    var anchors =
        widgets.stream()
            .filter(b -> b.visible && b.getWidth() >= 90 && b.getHeight() >= 18)
            .sorted(Comparator.comparingInt(AbstractWidget::getY))
            .toList();
    // Prefer a free slot next to the first full-width vanilla menu button.
    for (var anchor : anchors) {
      int y = anchor.getY();
      for (int x : new int[] {anchor.getX() + anchor.getWidth() + 4, anchor.getX() - 24}) {
        if (x < 2 || x + 20 > width - 2 || y < 1 || y + 20 > height - 1) continue;
        if (widgets.stream()
            .anyMatch(
                b ->
                    b.visible
                        && x < b.getX() + b.getWidth() + 1
                        && x + 21 > b.getX()
                        && y < b.getY() + b.getHeight() + 1
                        && y + 21 > b.getY())) continue;
        widgets.add(launcher(screen, x, y));
        return;
      }
    }
    widgets.add(launcher(screen, 6, 6));
  }

  static HarbourUI launcher(Screen screen, int x, int y) {
    return new HarbourUI(
        x, y, 20, 20, "Archipelago", null, false, () -> mc.gui.setScreen(new Panel(screen)));
  }

  static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, int edge, int fill) {
    g.fill(x + 2, y, x + w - 2, y + h, edge);
    g.fill(x, y + 2, x + w, y + h - 2, edge);
    g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
  }

  static void backdrop(GuiGraphicsExtractor g, int w, int h) {
    g.fillGradient(0, 0, w, h, 0xff0a2638, 0xff04111f);
    for (int y = 8; y < h; y += 24)
      for (int x = 8; x < w; x += 24) g.fill(x, y, x + 1, y + 1, 0x235496a3);
  }

  static void mast(GuiGraphicsExtractor g, int x, int y, int w, int h, String title) {
    float share = Math.min(1f, 7.4f * h / w);
    g.blit(SCENE, x, y, x + w, y + h, 0, 1, .5f - share / 2, .5f + share / 2);
    g.fill(x, y, x + w, y + h, 0x39071d2e);
    g.fill(x, y + h - 1, x + w, y + h, 0xff427e86);
    int line = y + (h - 8) / 2;
    if (h >= 35) {
      g.text(mc.font, "A R C H I P E L A G O", x + 12, line - 7, 0xff95e6d9);
      line += 6;
    }
    g.text(mc.font, title, x + 12, line, 0xffffe0a1);
  }

  static EditBox input(int x, int y, int w, int h, String label) {
    var box = new EditBox(mc.font, x + 6, y + (h - 8) / 2, w - 12, 11, Component.literal(label));
    box.setBordered(false);
    box.setHint(Component.literal(label).withColor(0x7394a6));
    box.setTooltip(Tooltip.create(Component.literal(label)));
    box.setTextColor(0xffe6f7f5);
    return box;
  }

  static void well(GuiGraphicsExtractor g, EditBox b, int height) {
    int x = b.getX() - 6, y = b.getY() - (height - 8) / 2;
    panel(g, x, y, b.getWidth() + 12, height, b.isFocused() ? 0xff71e4cd : 0xff366178, 0xff071c2b);
  }

  @Override
  protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
    int x = getX(), y = getY(), w = getWidth(), h = getHeight();
    if (launcher) {
      extractDefaultSprite(g);
      g.blit(ISLAND, x + 2, y + 2, x + 18, y + 18, 0, 1, 0, 1);
      return;
    }
    boolean hot = isHoveredOrFocused() && active;
    int border = !active ? 0xff1a3848 : hot ? 0xffffda8e : primary ? 0xff7be5cf : 0xff25465a;
    int fill =
        !active
            ? 0xff0a2132
            : primary ? (hot ? 0xff226d70 : 0xff18535b) : hot ? 0xff1a4354 : 0xff102b40;
    panel(g, x, y, w, h, border, fill);
    if ((primary && active) || hot)
      g.fill(x + 2, y + 2, x + 4, y + h - 2, hot ? 0xfffcd493 : 0xff72e5be);
    var font = mc.font;
    if (icon == null) {
      String label = getMessage().getString();
      if (font.width(label) > w - 8) label = font.plainSubstrByWidth(label, w - 14) + "…";
      g.text(
          font,
          label,
          x + (w - font.width(label)) / 2,
          y + (h - 8) / 2,
          !active ? 0xff557486 : hot ? 0xffffde9e : primary ? 0xffb7ffea : 0xffe0f0f3,
          false);
      return;
    }
    g.blit(icon, x + 7, y + h / 2 - 8, x + 23, y + h / 2 + 8, 0, 1, 0, 1);
    String title = getMessage().getString();
    if (font.width(title) > w - 31) title = font.plainSubstrByWidth(title, w - 38) + "…";
    g.text(
        font,
        title,
        x + 27,
        y + (h - 8) / 2,
        !active ? 0xff658496 : hot ? 0xffffe8b3 : 0xffe6f4f3,
        false);
    if (hot && font.width(title) < w - 44)
      g.text(font, "›", x + w - 11, y + (h - 8) / 2, 0xffffda8e, false);
  }
}
