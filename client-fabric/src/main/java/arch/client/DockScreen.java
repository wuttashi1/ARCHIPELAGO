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
  String layout = "";
  int filter, serverPage, serverPages, results, hours;
  final Map<Integer, UUID> faces = new HashMap<>();
  final Set<Integer> toggles = new HashSet<>();
  final List<Row> shortcuts = new ArrayList<>();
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
      if (line.startsWith("@")) {
        String[] data = line.substring(1).split("[|]", -1);
        if (data[0].equals("faces")) {
          for (int i = 1; i < data.length; i++) {
            String[] face = data[i].split(":");
            faces.put(Integer.parseInt(face[0]), UUID.fromString(face[1]));
          }
        } else {
          layout = data[0];
          if (players()) {
            serverPage = Integer.parseInt(data[1]);
            serverPages = Integer.parseInt(data[2]);
            filter = Integer.parseInt(data[3]);
            text = data[4];
            results = Integer.parseInt(data[5]);
            hours = Integer.parseInt(data[6]);
          }
        }
        continue;
      }
      String[] parts = line.split("\\|", 5);
      int slot = Integer.parseInt(parts[0]), kind = Integer.parseInt(parts[2]);
      if (slot < 0
          || slot >= 54
          || slots.get(slot)
          || kind < 0
          || kind > 2
          || !parts[1].matches("[a-z0-9_]{1,64}")) throw new IllegalArgumentException();
      slots.set(slot);
      if (parts[1].equals("lime_dye") || parts[1].equals("gray_dye")) toggles.add(slot);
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

  boolean players() {
    return layout.equals("players");
  }

  Row row(int slot) {
    return rows.stream().filter(r -> r.slot == slot).findFirst().orElse(null);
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
    if (players() && !failed) {
      directory();
      return;
    }
    if (layout.equals("home") && shortcuts.isEmpty()) {
      for (int slot : new int[] {51, 53}) {
        var r = row(slot);
        if (r != null) {
          shortcuts.add(r);
          rows.remove(r);
        }
      }
    }
    w = Math.min(414, width - 16);
    int line = Math.clamp((height - 74) / 6, 26, 34);
    top = height < 285 ? 28 : 40;
    int count = Math.clamp((height - top - 48) / line, 1, 6);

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
    if (confirmation() && !failed) {
      control(x + 10, bottom, (w - 26) / 2, row(23).label, () -> press(23, "L", ""));
      addRenderableWidget(
          new HarbourUI(
              x + 16 + (w - 26) / 2,
              bottom,
              (w - 26) / 2,
              19,
              row(21).label,
              "",
              true,
              () -> press(21, "L", "")));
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
    if (shortcuts.size() == 2) {
      int span = Math.min(80, (w - 128) / 2);
      int start = x + w - 35 - 2 * (span + 3);
      for (int i = 0; i < 2; i++) {
        Row r = shortcuts.get(i);
        addRenderableWidget(
            new HarbourUI(
                start + i * (span + 3),
                y + (top - 19) / 2,
                span,
                19,
                i == 0 ? tr("playerList") : tr("serverMenu"),
                "",
                i == 0,
                () -> press(r.slot, "L", "")));
      }
    }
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

  boolean confirmation() {
    return layout.equals("confirm") && row(21) != null && row(23) != null;
  }

  void directory() {
    w = Math.min(424, width - 14);
    top = height < 298 ? 25 : 37;
    int line = Math.clamp((height - top - 87) / 6, 20, 32);
    h = top + 80 + (serverPages > 1 ? 6 : Math.clamp(results, 3, 6)) * line;
    x = (width - w) / 2;
    y = (height - h) / 2;
    control(x + w - 28, y + (top - 19) / 2, 21, "×", this::onClose);
    int left = x + 8, ty = y + top + 5;
    box = HarbourUI.input(left, ty, w - 101, 19, tr("findName"));
    box.setMaxLength(16);

    box.setValue(text);
    box.setResponder(
        v -> {
          text = v.replaceAll("[^a-zA-Z0-9_]", "");
          if (!v.equals(text)) box.setValue(text);
        });
    addRenderableWidget(box);
    control(x + w - 90, ty, 21, "×", () -> press(4, "SEARCH", ""));
    addRenderableWidget(
        new HarbourUI(
            x + w - 65, ty, 57, 19, tr("findGo"), "", true, () -> press(4, "SEARCH", text)));
    ty += 23;
    int col = (w - 22) / 3;
    for (int i = 0; i < 3; i++) {
      Row r = row(i + 1);
      addRenderableWidget(
          new HarbourUI(
              left + i * (col + 3),
              ty,
              col,
              18,
              r.label.replace("✓ ", ""),
              "",
              filter == i,
              () -> press(r.slot, "SEARCH", text)));
    }
    ty += 23;
    int quick = Math.min(135, w / 3);
    int idx = 0;
    for (int slot : new int[] {10, 14, 19, 23, 28, 32}) {
      Row r = row(slot);
      if (r == null) continue;
      Row button = Objects.requireNonNull(row(slot + 1));
      addRenderableWidget(new Tile(r, left, ty + idx * line, w - 19 - quick, line - 2));
      addRenderableWidget(new Tile(button, x + w - 8 - quick, ty + idx * line, quick, line - 2));
      idx++;
    }
    if (idx == 0)
      addRenderableWidget(new Tile(Objects.requireNonNull(row(22)), left, ty + line, w - 16, 38));
    int bottom = y + h - 25;
    control(left, bottom, 61, "‹ " + tr("back"), () -> press(45, "L", ""));
    control(left + 65, bottom, Math.min(w - 217, 111), row(7).label, () -> press(7, "L", ""));
    if (serverPage > 0) control(x + w - 132, bottom, 26, "‹", () -> press(47, "L", ""));
    if (serverPage + 1 < serverPages)
      control(x + w - 34, bottom, 26, "›", () -> press(51, "L", ""));
  }

  @Override
  public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
    if (!failed && (e.key() == 257 || e.key() == 335) && box != null && box.isFocused()) {
      if (players()) press(4, "SEARCH", text);
      else if (question && !text.isBlank()) press(-1, "TEXT", text);
      return true;
    }
    if (e.key() == 256 && !failed && pending == null && (back || question)) {
      if (question) press(-1, "CANCEL", "");
      else press(45, "L", "");
      return true;
    }
    return super.keyPressed(e);
  }

  @Override
  public boolean mouseScrolled(double px, double py, double dx, double dy) {
    if (failed
        || question
        || pending != null
        || dy == 0
        || px < x
        || px > x + w
        || py < y
        || py > y + h) return false;
    if (players()) {
      int s = dy < 0 ? 51 : 47;
      if (row(s) != null) press(s, "L", "");
    } else {
      int next = Math.clamp(page + (dy < 0 ? 1 : -1), 0, Math.max(0, (rows.size() - 1) / capacity));
      if (page != next) {
        page = next;
        rebuildWidgets();
      }
    }
    return true;
  }

  void avatar(GuiGraphicsExtractor g, Row row, int px, int py) {
    UUID id = faces.get(row.slot);
    if (id == null) {
      g.fakeItem(row.icon, px, py);
      return;
    }
    var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(id);
    if (info != null) {
      var skin = info.getSkin().body().texturePath();
      g.blit(skin, px, py, px + 16, py + 16, .125f, .25f, .125f, .25f);
      g.blit(skin, px, py, px + 16, py + 16, .625f, .75f, .125f, .25f);
    } else {
      int[] palette = {0xff345575, 0xff496698, 0xff835d77, 0xff34756f, 0xff77577f};
      int colour = palette[Math.floorMod(id.hashCode(), palette.length)];
      HarbourUI.panel(g, px, py, 16, 16, colour, colour);
      if (!row.label.isBlank())
        g.centeredText(
            font, row.label.substring(0, 1).toUpperCase(Locale.ROOT), px + 8, py + 4, 0xffeff7fb);
    }
    if (players())
      g.fill(px + 12, py + 12, px + 17, py + 17, info == null ? 0xff879eaf : 0xff60ebb0);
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
      if (players() && faces.containsKey(r.slot)) {
        setTooltip(
            Tooltip.create(Component.literal(String.join("\n", r.hint.lines().skip(1).toList()))));
      } else
        setTooltip(
            Tooltip.create(Component.literal(r.label + (r.hint.isBlank() ? "" : "\n" + r.hint))));
      setTooltipDelay(java.time.Duration.ofMillis(520));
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
      boolean toggle =
          row.kind == 1
              && toggles.contains(row.slot)
              && (row.label.startsWith("✓ ") || row.label.startsWith("× "));
      boolean on = toggle && row.label.startsWith("✓");
      boolean quick = toggle && players();
      int edge = hot ? 0xff6edac7 : on ? 0xff326e68 : 0xff25475a;
      HarbourUI.panel(
          g,
          x,
          y,
          w,
          h,
          edge,
          hot ? 0xff165158 : on ? 0xff113c40 : row.kind == 0 ? 0xff142e3e : 0xff0e2b3d);
      int left = x + (toggle ? 8 : 27);
      int room = w - (left - x) - (toggle ? 36 : 6);
      if (toggle) {
        int tx = x + w - 30, ty = y + (h - 12) / 2;
        HarbourUI.panel(
            g, tx, ty, 24, 12, on ? 0xff59dcb2 : 0xff59778a, on ? 0xff28ac89 : 0xff354f61);
        int sx = tx + (on ? 14 : 2);
        g.fill(sx, ty + 2, sx + 8, ty + 10, on ? 0xffffffff : 0xffb5c8d4);
      } else avatar(g, row, x + 6, y + (h - 16) / 2);
      String label = toggle ? row.label.substring(2) : row.label;
      String hint = row.hint.lines().findFirst().orElse("");
      if (quick) {
        label = tr("skipBuild") + " " + hours + " " + tr("shortHours");
        hint = on ? tr("buildOn") : tr("buildDefault");
      }
      boolean detail = h >= 23 && !hint.isBlank();
      int base = y + (h - (detail ? 19 : 8)) / 2;
      if (players() && !toggle && row.kind == 1 && !detail) {
        int tag = font.width(hint);
        if (font.width(label) + tag + 10 <= room)
          g.text(font, hint, x + w - tag - 6, base, 0xff9abacc, false);
      }
      g.text(
          font,
          clip(label, room),
          left,
          base,
          on ? 0xff95f3c9 : row.kind == 0 ? 0xffffd896 : 0xffe6f4f3,
          false);
      if (detail)
        g.text(font, clip(hint, room), left, base + 11, hot ? 0xffbbe6df : 0xff98bdce, false);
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
        clip(
            question
                ? tr("settingsMenu")
                : getTitle().getString() + (players() ? " · " + results : ""),
            shortcuts.isEmpty() ? w - 52 : w - 54 - 2 * (Math.min(80, (w - 128) / 2) + 3)));
    if (confirmation() && !failed) {
      var lines = font.split(Component.literal(row(21).hint), w - 32);
      int yy = y + top + (h - top - 30 - Math.min(4, lines.size()) * 11) / 2;
      for (var line : lines.stream().limit(4).toList()) {
        g.text(font, line, x + (w - font.width(line)) / 2, yy, 0xffe6f4f3, false);
        yy += 11;
      }
    }
    if (players() && !failed) {
      String heading = clip(tr("spawnBuild"), w / 2 - 32);
      g.text(font, heading, x + w - 37 - font.width(heading), y + (top - 8) / 2, 0xffffefc5, true);
      HarbourUI.well(g, box, 19);
      String count = pending != null ? tr("dockWait") : (serverPage + 1) + " / " + serverPages;
      g.centeredText(font, clip(count, 70), x + w - 70, y + h - 19, 0xff9fcec9);
    }
    if (question && !failed) {
      g.text(font, clip(getTitle().getString(), w - 26), x + 13, y + 52, 0xffe3f7f5, false);
      HarbourUI.well(g, box, 24);
    }
    String status =
        failed
            ? tr("dockRetry")
            : pending != null
                ? tr("dockWait")
                : !players() && capacity > 0 && rows.size() > capacity
                    ? (page + 1) + "  /  " + ((rows.size() + capacity - 1) / capacity)
                    : "";
    if (!status.isEmpty()
        && (!question || failed)
        && (!players() || failed)
        && (!confirmation() || failed))
      g.centeredText(font, status, width / 2, failed ? y + 66 : y + h - 21, 0xff8cdace);
    super.extractRenderState(g, mx, my, delta);
  }
}
