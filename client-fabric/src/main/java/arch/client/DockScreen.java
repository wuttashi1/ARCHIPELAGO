package arch.client;

import static arch.client.Library.mc;
import static arch.client.Panel.tr;

import arch.Wire;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** The server owns every action. These rows carry display data and slot numbers only. */
final class DockScreen extends Screen {
  record Row(int slot, ItemStack icon, int kind, String label, String hint) {}

  final List<Row> rows = new ArrayList<>();
  final UUID token;
  final boolean question;
  boolean back, failed;
  int page, x, y, w, h, top, capacity;
  EditBox box;
  String text = "";
  UUID pending;
  long sent;

  DockScreen(Wire msg) {
    super(Component.literal(msg.get(0)));
    token = msg.id();
    question = msg.op().equals("MENU_INPUT");
    if (msg.get(0).length() > 256) throw new IllegalArgumentException();
    var slots = new BitSet();
    for (String line : msg.fields().subList(1, msg.fields().size())) {
      if (line.length() > 2048) throw new IllegalArgumentException();
      String[] parts = line.split("\\|", 5);
      int slot = Integer.parseInt(parts[0]), kind = Integer.parseInt(parts[2]);
      if (slot < 0
          || slot >= 54
          || slots.get(slot)
          || kind < 0
          || kind > 2
          || !parts[1].matches("[a-z0-9_]{1,64}")) throw new IllegalArgumentException();
      slots.set(slot);
      if (slot == 45) {
        back = true;
        continue;
      }
      var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(parts[1]));
      rows.add(
          new Row(
              slot,
              new ItemStack(item),
              kind,
              parts[3],
              parts.length == 5 ? parts[4].replace('|', '\n') : ""));
    }
  }

  public boolean isPauseScreen() {
    return false;
  }

  void rebuild() {
    rebuildWidgets();
  }

  void press(int slot, String operation, String value) {
    if (pending != null) return;
    pending = Link.query("MENU_ACTION", token.toString(), "" + slot, operation, value);
    sent = System.nanoTime();
  }

  public void tick() {
    if (pending != null && !failed && System.nanoTime() - sent > 10_000_000_000L) {
      failed = true;
      rebuildWidgets();
    }
  }

  public void onClose() {
    if (pending == null) Link.closePage(token);
    mc.gui.setScreen(null);
  }

  void control(int x, int y, int width, String label, Runnable task) {
    addRenderableWidget(new HarbourUI(x, y, width, 19, label, "", false, task));
  }

  protected void init() {
    w = Math.min(388, width - 22);
    int line = Math.clamp((height - 92) / 6, 23, 32);
    top = height < 285 ? 28 : 40;
    int count = Math.clamp((height - top - 52) / line, 1, 6);
    capacity = count * 2;
    page = Math.min(page, Math.max(0, (rows.size() - 1) / capacity));
    h =
        question || failed
            ? 138
            : top + 40 + Math.max(2, Math.min(count, (rows.size() + 1) / 2)) * line;
    x = (width - w) / 2;
    y = (height - h) / 2;
    int bottom = y + h - 27;
    control(x + w - 28, y + (top - 19) / 2, 21, "×", this::onClose);
    if (failed) {
      control(
          x + 9,
          bottom,
          w - 18,
          tr("dockRetry"),
          () -> {
            onClose();
            mc.getConnection().sendCommand("island menu");
          });
      return;
    }
    if (question) {
      box = HarbourUI.input(x + 12, y + 72, w - 24, 24, "");
      box.setMaxLength(220);
      box.setValue(text);
      box.setResponder(s -> text = s);
      addRenderableWidget(box);
      setInitialFocus(box);
      control(x + 9, bottom, 90, "‹ " + tr("back"), () -> press(-1, "CANCEL", ""));
      control(
          x + w - 122,
          bottom,
          113,
          tr("dockApply"),
          () -> {
            if (!text.isBlank()) press(-1, "TEXT", text);
          });
      return;
    }
    for (int i = 0; i < capacity && i + page * capacity < rows.size(); i++) {
      Row row = rows.get(i + page * capacity);
      int col = (w - 20) / 2;
      addRenderableWidget(
          new Tile(row, x + 8 + i % 2 * (col + 4), y + top + 6 + i / 2 * line, col, line - 3));
    }
    if (back) control(x + 8, bottom, 78, "‹ " + tr("back"), () -> press(45, "L", ""));
    else
      control(
          x + 8,
          bottom,
          91,
          tr("settings"),
          () -> {
            if (pending != null) return;
            onClose();
            var panel = new Panel(null);
            mc.gui.setScreen(panel);
            panel.go(Panel.Tab.SETTINGS);
          });
    if (page > 0)
      control(
          x + w - 67,
          bottom,
          27,
          "‹",
          () -> {
            page--;
            rebuildWidgets();
          });
    if ((page + 1) * capacity < rows.size())
      control(
          x + w - 35,
          bottom,
          27,
          "›",
          () -> {
            page++;
            rebuildWidgets();
          });
  }

  String clip(String s, int max) {
    return font.width(s) > max ? font.plainSubstrByWidth(s, max - 8) + "…" : s;
  }

  class Tile extends Button {
    final Row row;

    Tile(Row r, int x, int y, int w, int h) {
      super(
          x,
          y,
          w,
          h,
          Component.literal(r.label),
          b -> {
            if (r.kind != 0) press(r.slot, "L", "");
          },
          DEFAULT_NARRATION);
      row = r;
      setTooltip(
          Tooltip.create(Component.literal(r.label + (r.hint.isBlank() ? "" : "\n" + r.hint))));
    }

    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
      if (row.kind == 2 && e.button() == 1 && isMouseOver(e.x(), e.y())) {
        press(row.slot, "R", "");
        return true;
      }
      return super.mouseClicked(e, twice);
    }

    protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
      int x = getX(), y = getY(), h = getHeight(), w = getWidth();
      boolean hot = isHoveredOrFocused() && row.kind != 0;
      int accent =
          row.label.startsWith("✓")
              ? 0xff8fe1a2
              : row.label.startsWith("×") ? 0xffafb9cb : row.kind == 0 ? 0xffffd896 : 0xffe6f4f3;
      HarbourUI.panel(
          g,
          x,
          y,
          w,
          h,
          hot ? 0xff6edac7 : 0xff25475a,
          hot ? 0xff165158 : row.kind == 0 ? 0xff142e3e : 0xff0e2b3d);
      g.fakeItem(row.icon, x + 6, y + (h - 16) / 2);
      boolean detail = h >= 24 && !row.hint.isBlank();
      g.text(font, clip(row.label, w - 32), x + 27, y + (h - (detail ? 19 : 8)) / 2, accent, false);
      if (detail)
        g.text(
            font,
            clip(row.hint.lines().findFirst().orElse(""), w - 32),
            x + 27,
            y + (h - 19) / 2 + 11,
            hot ? 0xffabdfd7 : 0xff91b4c5,
            false);
    }
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    g.fill(0, 0, width, height, 0x42051524);
    HarbourUI.panel(g, x, y, w, h, 0xff427e86, 0xfb081b2a);
    HarbourUI.mast(
        g,
        x + 1,
        y + 1,
        w - 2,
        top,
        clip(question ? tr("settingsMenu") : getTitle().getString(), w - 52));
    if (question && !failed) {
      g.text(font, clip(getTitle().getString(), w - 26), x + 13, y + 52, 0xffe3f7f5, false);
      HarbourUI.well(g, box, 24);
    }
    String status =
        failed
            ? tr("dockRetry")
            : pending != null
                ? tr("dockWait")
                : rows.size() > capacity
                    ? (page + 1) + "  /  " + ((rows.size() + capacity - 1) / capacity)
                    : "";
    if (!status.isEmpty() && (!question || failed))
      g.centeredText(font, status, width / 2, failed ? y + 66 : y + h - 21, 0xff8cdace);
    super.extractRenderState(g, mx, my, delta);
  }
}
