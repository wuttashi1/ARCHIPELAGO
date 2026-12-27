package arch.client;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Same accept, cancel, narration and Escape behaviour as the game confirmation. */
final class HarbourConfirm extends ConfirmScreen {
  int x, y, w, h;
  List<FormattedCharSequence> lines;

  final String accept;

  HarbourConfirm(BooleanConsumer callback, Component title, Component body) {
    this(callback, title, body, Panel.tr("confirm"));
  }

  HarbourConfirm(BooleanConsumer callback, Component title, Component body, String accept) {
    super(callback, title, body);
    this.accept = accept;
  }

  protected void init() {
    w = Math.min(342, width - 26);
    lines = font.split(message, w - 26);
    h = 92 + lines.size() * 13;
    x = (width - w) / 2;
    y = (height - h) / 2;
    yesButton =
        addRenderableWidget(
            new HarbourUI(
                x + 9,
                y + h - 32,
                w / 2 - 11,
                23,
                accept,
                "emerald",
                true,
                () -> callback.accept(true)));
    noButton =
        addRenderableWidget(
            new HarbourUI(
                x + w / 2 + 2,
                y + h - 32,
                w / 2 - 11,
                23,
                Panel.tr("cancel"),
                "oak_door",
                false,
                () -> callback.accept(false)));
  }

  protected void repositionElements() {
    rebuildWidgets();
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    HarbourUI.backdrop(g, width, height);
    HarbourUI.panel(g, x - 2, y - 2, w + 4, h + 4, 0xff427881, 0xff081d2c);
    HarbourUI.mast(g, x, y, w, 37, font.plainSubstrByWidth(title.getString(), w - 24));
    for (int i = 0; i < lines.size(); i++)
      g.text(font, lines.get(i), x + 12, y + 49 + i * 13, 0xffdbeced);
    super.extractRenderState(g, mx, my, delta);
  }
}
