package arch.client;

import static arch.client.Library.mc;
import static arch.client.Panel.tr;

import arch.*;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.input.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class Charts extends Screen {
  static final Map<String, int[]> cache = new LinkedHashMap<>();
  static boolean animate = true;

  static void clear() {
    cache.clear();
  }

  static String[] row(String raw) {
    var a = Panel.split(raw);
    if (a.length != 16
        || a[1].length() > 40
        || !Survey.WATER.equals(a[11])
        || Base64.getDecoder().decode(a[13]).length != 32
        || !Spec.read(a[15].replace('~', '|')).id().toString().equals(a[0]))
      throw new IllegalArgumentException();
    UUID.fromString(a[10]);
    Long.parseLong(a[12]);
    Integer.parseInt(a[14]);
    return a;
  }

  static String direction() {
    var t = Link.trip;
    if (t.size() != 10 || mc.player == null) return "";
    if (!Boolean.parseBoolean(t.get(7))
        || mc.level.dimension() != net.minecraft.world.level.Level.OVERWORLD) return tr("PORTAL");
    double x = Integer.parseInt(t.get(1)) + .5 - mc.player.getX(),
        z = Integer.parseInt(t.get(2)) + .5 - mc.player.getZ();
    int angle =
        Math.floorMod(
            (int) Math.round((Math.atan2(-x, z) * 180 / Math.PI - mc.player.getYRot()) / 45), 8);
    return "↑↗→↘↓↙←↖".charAt(angle)
        + "  "
        + Panel.split(t.getFirst())[1]
        + (Boolean.parseBoolean(t.get(8)) ? "   " + (int) Math.hypot(x, z) + " m" : "");
  }

  static final String[][] choices = {
    {"", "Small", "Medium", "Large", "Huge"},
    {"", "tropical", "forest", "mountainous", "snowy", "desert", "rocky", "jungle", "mixed"},
    {"", "Easy", "Normal", "Hard"},
    {"AREA", "DIFFICULTY", "DIVERSITY", "RANDOM"}
  };
  static final String[] filters = {"sizes", "biomes", "difficulty", "sort"};
  final int[] index = new int[4];
  final Screen back;
  int mode, page, selected, offset, salt = 1, debounce, timeout, age;
  int left, right, top, bottom, mx, my;
  boolean options, loaded, fetching, textureReady, approval, awaitClaim;
  double zoom = 1, panX, panY;
  String query = "", message = "", key = "", settings = "";
  List<String[]> rows = List.of();
  String[] focus;
  EditBox input;
  UUID request, imageRequest;
  Identifier texture = Identifier.parse("archipelago:chart_a");
  Identifier previous = Identifier.parse("archipelago:chart_b");
  boolean outgoing, lastOnPage;
  int slide = 1;
  long shown, scrollStarted;
  double fromOffset;

  int stride() {
    return Math.clamp((bottom - top - 46) / 5, 27, 42);
  }

  int visibleCount() {
    return Math.max(1, (bottom - top - 46) / stride());
  }

  float ease(long start) {
    if (!animate || start == 0) return 1f;
    double v = Math.clamp((System.nanoTime() - start) / 290000000.0, 0, 1);
    return (float) (1 - (1 - v) * (1 - v) * (1 - v));
  }

  void releasePrevious() {
    if (outgoing) mc.getTextureManager().release(previous);
    outgoing = false;
  }

  double scrollPosition() {
    return fromOffset + (offset - fromOffset) * ease(scrollStarted);
  }

  void position(int row) {
    int dest = Math.clamp(offset, Math.max(0, row - visibleCount() + 1), row);
    if (dest != offset) {
      fromOffset = scrollPosition();
      scrollStarted = System.nanoTime();
      offset = dest;
    }
  }

  record Hit(int x, int y, int w, int h, Runnable fn) {
    boolean has(double px, double py) {
      return px >= x && px < x + w && py >= y && py < y + h;
    }
  }

  final List<Hit> hits = new ArrayList<>();

  Charts(Screen back, int mode) {
    super(Component.literal("ARCHIPELAGO"));
    this.back = back;
    this.mode = mode;
  }

  protected void init() {
    left = Math.clamp(width / 4, 82, 190);
    right = width - left;
    top = 46;
    bottom = height - 42;
    input =
        addRenderableWidget(
            new EditBox(font, 10, top + 3, left - 20, 14, Component.literal(tr("search"))));
    input.setHint(Component.literal(tr("search")));
    input.setMaxLength(40);
    input.setBordered(false);
    input.setTextColor(PAPER);
    input.setY(top + 8);
    input.setX(14);
    input.setWidth(left - 27);
    input.setValue(query);
    input.setResponder(
        s -> {
          query = s;
          if (!approval) {
            page = 0;
            debounce = 6;
            discard();
          }
        });
    input.visible = mode == 0 || mode == 3;
    if (!loaded && !awaitClaim) load();
    else if (focus != null) {
      position(selected);
      select(focus);
    }
  }

  public boolean isPauseScreen() {
    return false;
  }

  public void onClose() {
    if (approval) {
      approval = false;
      input.setValue("");
      load();
      return;
    }
    mc.gui.setScreen(back);
  }

  public void removed() {
    discard();
    releasePrevious();
    if (textureReady) {
      mc.getTextureManager().release(texture);
      textureReady = false;
    }
  }

  void discard() {
    Link.out.removeIf(w -> w.id().equals(request) || w.id().equals(imageRequest));
    request = imageRequest = null;
    fetching = false;
    timeout = 0;
  }

  void change(int newMode) {
    discard();
    mode = newMode;
    page = offset = selected = 0;
    focus = null;
    rows = List.of();
    options = approval = loaded = false;
    query = "";
    rebuildWidgets();
  }

  String choice(int k) {
    return choices[k][index[k]];
  }

  int noNext = -1;

  void load() {
    discard();
    if (textureReady) {
      mc.getTextureManager().release(texture);
      textureReady = false;
    }
    message = "";
    focus = null;
    rows = List.of();
    timeout = 160;
    loaded = false;
    fetching = true;
    selected = offset = 0;
    scrollStarted = 0;
    fromOffset = 0;
    releasePrevious();
    if (!lastOnPage && page == 0) noNext = -1;
    if (mode == 1) request = Link.query("JOURNEY", "info", "sync");
    else if (mode == 2) request = Link.query("STARTER", "info");
    else
      request =
          Link.query(
              "SURVEYS",
              "" + page,
              Survey.WATER,
              query,
              choice(0),
              choice(1),
              choice(2),
              choice(3),
              "" + salt);
  }

  void select(String[] current) {
    imageRequest = null;
    focus = current;
    age = 0;
    zoom = 1;
    panX = panY = 0;
    key = String.join("/", Link.server, current[10], current[11], current[0], current[12], "96");
    if (textureReady) {
      releasePrevious();
      var swap = previous;
      previous = texture;
      texture = swap;
      outgoing = true;
      textureReady = false;
    }
    shown = 0;
    if (cache.containsKey(key)) upload(cache.get(key));
    else {
      imageRequest = Link.query("CHART", current[0], current[10], current[11], current[12]);
      timeout = 160;
    }
  }

  void upload(int[] pixels) {
    int n = ChartArt.SIZE;
    var img = new NativeImage(n, n, false);
    for (int j = 0; j < pixels.length; j++) img.setPixel(j % n, j / n, pixels[j]);
    mc.getTextureManager().register(texture, new DynamicTexture(() -> "ARCH / Survey", img));
    shown = System.nanoTime();
    textureReady = true;
    timeout = 0;
  }

  void receive(Wire w) {
    switch (w.op()) {
      case "INVALIDATE" -> {
        if (!awaitClaim) load();
      }
      case "SURVEYS" -> {
        if (!w.id().equals(request)) return;
        fetching = false;
        loaded = true;
        timeout = 0;
        rows = w.fields().stream().map(Charts::row).toList();
        if (!rows.isEmpty()) {
          selected = lastOnPage ? rows.size() - 1 : 0;
          position(selected);
          select(rows.get(selected));
        } else if (page > 0) {
          page--;
          lastOnPage = true;
          noNext = page;
          load();
          return;
        } else message = tr("empty");
        lastOnPage = false;
      }
      case "CHART" -> {
        if (!w.id().equals(imageRequest)
            || focus == null
            || !w.get(0).equals(focus[0])
            || !w.get(1).equals(focus[10])
            || !w.get(2).equals(focus[11])
            || !w.get(3).equals(focus[12])) return;
        String token = key;
        Library.worker.execute(
            () -> {
              try {
                int[] pixels = ChartArt.render(w.get(4));
                mc.execute(
                    () -> {
                      if (!token.equals(key)
                          || mc.gui.screen() != this
                          || !w.id().equals(imageRequest)) return;
                      if (cache.size() >= 24) cache.remove(cache.keySet().iterator().next());
                      cache.put(key, pixels);
                      upload(pixels);
                    });
              } catch (Exception e) {
                Library.error(e);
              }
            });
      }
      case "JOURNEY" -> {
        if (awaitClaim
            && !Link.trip.isEmpty()
            && focus != null
            && Link.trip.getFirst().startsWith(focus[0])) {
          awaitClaim = false;
          change(1);
          return;
        }
        if (mode != 1) return;
        message = "";
        loaded = true;
        fetching = false;
        timeout = 0;
        if (!Link.trip.isEmpty()) select(row(Link.trip.get(9)));
        else message = tr("NO_ISLAND");
      }
      case "STARTER" -> {
        fetching = false;
        loaded = true;
        timeout = 0;
        if (!w.get(0).isEmpty()) select(row(w.get(0)));
        message = w.get(1);
        if (message.equals("SCANNING") || message.equals("NOT_CONFIGURED")) message = tr(message);
        if (message.startsWith("pvp=") || message.startsWith("enabled=")) settings = message;
        if (mode == 3 && message.equals("OK")) change(2);
      }
      case "CLAIM_PREPARE" -> {
        if (awaitClaim && focus != null && Spec.hash(focus[15].replace('~', '|')).equals(Link.hash))
          Link.send("CLAIM_CONFIRM", Link.token, Link.hash);
      }
      case "REQUEST_SUBMIT" -> {
        approval = false;
        input.setValue("");
        message = "✓";
      }
      case "ERROR" -> {
        if (!w.id().equals(request)
            && !awaitClaim
            && !w.id().equals(imageRequest)
            && mode == 0
            && !approval) return;
        fetching = awaitClaim = false;
        timeout = 0;
        message = tr(w.get(0));
        if (w.get(0).equals("APPROVAL_NEEDED")) {
          approval = true;
          input.setValue("");
          input.setHint(Component.literal(tr("reason")));
        }
      }
    }
  }

  public void tick() {
    age++;
    if (!Link.online()) {
      mc.gui.setScreen(null);
      return;
    }
    if (debounce > 0 && --debounce == 0 && !approval) load();
    if (timeout > 0 && --timeout == 0) {
      discard();
      awaitClaim = false;
      message = tr("timeout");
    }
  }

  void confirm(String text, Runnable ok) {
    mc.gui.setScreen(
        new HarbourConfirm(
            yes -> {
              mc.gui.setScreen(this);
              if (yes) ok.run();
            },
            Component.literal(focus == null ? tr("starter") : focus[1]),
            Component.literal(text)));
  }

  void primary() {
    if (focus == null || !textureReady || awaitClaim || debounce > 0) return;
    if (mode == 0) {
      if (approval) {
        if (!query.isBlank()) Link.send("REQUEST_SUBMIT", focus[15].replace('~', '|'), query);
        return;
      }
      confirm(
          tr("months") + " · " + tr("sail"),
          () -> {
            String s = focus[15].replace('~', '|');
            awaitClaim = true;
            timeout = 160;
            request = Link.query("CLAIM_PREPARE", s, Spec.hash(s));
          });
    } else if (mode == 3) confirm(tr("starter"), () -> Link.send("STARTER", "set", focus[0]));
    else if (mode == 1 && Link.trip.size() == 10 && Link.trip.get(6).isEmpty())
      confirm(
          tr("warning"),
          () -> {
            Link.send("JOURNEY", "travel");
            Link.send("JOURNEY", "travel", "confirm");
          });
  }

  boolean canNext() {
    return rows.size() == 8 && noNext != page && page < 999;
  }

  void flip(int dir) {
    if (fetching || awaitClaim || approval || (dir < 0 ? page == 0 : !canNext())) return;
    slide = dir;
    page += dir;
    lastOnPage = dir < 0;
    load();
  }

  void pick(int next) {
    if (approval || awaitClaim || next == selected || next < 0 || next >= rows.size()) return;
    slide = next > selected ? 1 : -1;
    selected = next;
    position(next);
    select(rows.get(next));
  }

  void move(int delta) {
    if (rows.isEmpty() || fetching || awaitClaim || approval) return;
    int next = selected + delta;
    if (next < 0 || next >= rows.size()) {
      if (delta < 0 ? page > 0 : canNext()) flip(delta);
      else if (page == 0 && rows.size() > 1) {
        pick(Math.floorMod(next, rows.size()));
        slide = delta;
      }
      return;
    }
    pick(next);
  }

  public boolean keyPressed(KeyEvent e) {
    if (e.key() == 256) {
      onClose();
      return true;
    }
    if (!input.isFocused()) {
      if (e.key() >= 262 && e.key() <= 265) {
        move(e.key() == 264 || e.key() == 262 ? 1 : -1);
        return true;
      }
      if (e.key() == 257) {
        primary();
        return true;
      }
    }
    return super.keyPressed(e);
  }

  public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
    if (e.button() == 0)
      for (Hit h : hits.reversed())
        if (h.has(e.x(), e.y())) {
          input.setFocused(false);
          h.fn.run();
          return true;
        }
    return super.mouseClicked(e, twice);
  }

  public boolean mouseScrolled(double x, double y, double dx, double dy) {
    if (dy == 0) {
      if (dx != 0) move(dx < 0 ? 1 : -1);
      return true;
    }
    if (x > left && x < right && y >= top && y < bottom && textureReady) {
      zoom = Math.clamp(zoom * Math.pow(1.25, dy), 1, 6);
      if (zoom == 1) panX = panY = 0;
    } else move(dy < 0 ? 1 : -1);
    return true;
  }

  public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
    if (e.x() > left && e.x() < right && zoom > 1) {
      double limit = (zoom - 1) * (bottom - top) * .5;
      panX = Math.clamp(panX + dx, -limit, limit);
      panY = Math.clamp(panY + dy, -limit, limit);
      return true;
    }
    return super.mouseDragged(e, dx, dy);
  }

  static final int PAPER = 0xffedf7f4,
      TEAL = 0xff7be1d2,
      DIM = 0xff95b8c5,
      GOLD = 0xffffc274,
      SEA = 0xff0b2233;

  String fit(String s, int w) {
    return font.width(s) > w ? font.plainSubstrByWidth(s, Math.max(1, w - 7)) + "…" : s;
  }

  void button(
      GuiGraphicsExtractor g,
      int x,
      int y,
      int w,
      int h,
      String label,
      boolean strong,
      Runnable fn) {
    var hit = new Hit(x, y, w, h, fn);
    if (fn != null) hits.add(hit);
    boolean hover = hit.has(mx, my) && fn != null;
    boolean on = fn != null;
    int bg =
        !on
            ? 0xff0d2230
            : strong ? (hover ? 0xffa4efcf : 0xff63d9bd) : hover ? 0xff215069 : 0xff102f44;
    int edge = !on ? 0xff1a3342 : strong ? 0xffb3f9dc : hover ? 0xff63c5c6 : 0xff245069;
    HarbourUI.panel(g, x, y, w, h, edge, bg);
    int color = !on ? 0xff7897a4 : strong ? 0xff072938 : hover ? 0xffffde9a : PAPER;
    String title = fit(label, w - 6);
    g.text(font, title, x + (w - font.width(title)) / 2, y + (h - 8) / 2, color, false);
  }

  void drawChart(GuiGraphicsExtractor g, Identifier picture, int cx, int cy, int r) {
    int d = (r * ChartArt.N + 48) / 96;
    g.blit(picture, cx - d, cy - d, cx + d, cy + d, 0, 1, 0, 1);
  }

  void compass(GuiGraphicsExtractor g, int x, int y) {
    for (int k = 0; k < 8; k++) {
      int s = (7 - k) / 3;
      g.fill(x - s, y - k, x + 1 + s, y + 1 - k, 0xffffda83);
      g.fill(x - s, y + 1 + k, x + 1 + s, y + 2 + k, 0xff6694a7);
    }
    g.fill(x - 5, y, x + 6, y + 1, 0xffb4eee3);
    g.fill(x - 1, y - 1, x + 2, y + 2, 0xfffff8dd);
    g.text(font, "N", x - 2, y - 17, PAPER, false);
  }

  void map(GuiGraphicsExtractor g) {
    int cx = (left + right) / 2, cy = (top + bottom) / 2;
    int side = Math.min(right - left - 22, bottom - top - 8);
    int r = Math.max(1, (int) (side * .398 * zoom));
    int dx = cx + (int) panX, dy = cy + (int) panY;
    int span = right - left - 6;
    int x0 = left + 3;
    g.enableScissor(x0, top, right - 3, bottom);
    g.fillGradient(x0, top, right - 3, bottom, 0xff0e4159, 0xff072d45);
    for (int j = 0; j < span * (bottom - top) / 380; j++) {
      int x = x0 + Math.floorMod(j * 11731 ^ (j * j * 343), span);
      int y = top + Math.floorMod(j * 13571 ^ (j * 547), bottom - top);
      g.fill(x, y, x + 2 + j % 5, y + 1, 0x2457babb);
    }
    int grid = Math.max(28, r / 3);
    for (int x = x0 + Math.floorMod(dx - x0, grid); x < right; x += grid)
      g.fill(x, top, x + 1, bottom, 0x144fb7c3);
    for (int y = top + Math.floorMod(dy - top, grid); y < bottom; y += grid)
      g.fill(x0, y, right, y + 1, 0x144fb7c3);
    float t = textureReady ? ease(shown) : 0;
    if (outgoing && t < 1 && (textureReady || timeout > 0))
      drawChart(g, previous, cx - (int) (slide * span * t), cy, (int) (side * .398));
    else if (outgoing) releasePrevious();
    if (textureReady && focus != null) {
      int shift = (int) ((1 - t) * slide * span * (outgoing ? 1 : .12));
      drawChart(g, texture, dx + shift, dy, (int) (r * (.94 + .06 * t)));
    }
    compass(g, left + 17, top + 23);
    if (focus != null && textureReady) {
      int len = Math.max(12, side / 5);
      g.fill(left + 12, bottom - 10, left + 12 + len, bottom - 9, PAPER);
      for (int k = 0; k <= 2; k++)
        g.fill(left + 12 + k * len / 2, bottom - 13, left + 13 + k * len / 2, bottom - 9, PAPER);
      g.text(
          font,
          Math.max(1, Integer.parseInt(focus[14]) * len / (2 * r)) + " m",
          left + 12,
          bottom - 23,
          PAPER);
      String scale = String.format(Locale.ROOT, "%.1f×", zoom);
      g.text(font, scale, right - 11 - font.width(scale), top + 9, PAPER);
      if (zoom > 1)
        button(
            g,
            right - 48,
            bottom - 20,
            39,
            14,
            "1:1",
            false,
            () -> {
              zoom = 1;
              panX = panY = 0;
            });
    } else if (fetching || (focus != null && timeout > 0)) {
      g.centeredText(font, tr("loading") + ".".repeat(animate ? age / 6 % 4 : 1), cx, cy, TEAL);
    } else {
      g.centeredText(font, fit(message, span - 10), cx, cy, DIM);
    }
    if ((rows.size() > 1 || page > 0) && zoom == 1 && !approval && !awaitClaim) {
      button(g, left + 7, cy - 11, 14, 22, "‹", false, () -> move(-1));
      button(g, right - 21, cy - 11, 14, 22, "›", false, () -> move(1));
      int first = cx - (rows.size() * 6 - 3) / 2;
      for (int i = 0; i < rows.size(); i++) {
        int n = i, x = first + i * 6;
        g.fill(x, bottom - 12, x + 3, bottom - 9, i == selected ? GOLD : 0xff437087);
        hits.add(new Hit(x - 1, bottom - 15, 6, 9, () -> pick(n)));
      }
    }
    g.disableScissor();
  }

  void thumb(GuiGraphicsExtractor g, String[] data, int x, int y) {
    byte[] mask = Base64.getDecoder().decode(data[13]);
    int leaf =
        switch (data[6]) {
          case "desert" -> 0xffffce77;
          case "snowy" -> 0xffd5efff;
          case "rocky", "mountainous" -> 0xffabbeb2;
          case "tropical", "jungle" -> 0xff65d89c;
          default -> 0xffa1d970;
        };
    g.fill(x - 2, y - 2, x + 18, y + 18, 0xff0b425b);
    for (int b = 0; b < 256; b++) {
      if ((mask[b / 8] & (1 << (b % 8))) == 0) continue;
      int u = x + b % 16, v = y + b / 16;
      g.fill(u - 1, v - 1, u + 2, v + 2, 0xff2a998f);
    }
    for (int b = 0; b < 256; b++)
      if ((mask[b / 8] & (1 << (b % 8))) != 0) {
        int u = x + b % 16, v = y + b / 16;
        g.fill(
            u,
            v,
            u + 1,
            v + 1,
            b < 16 || (mask[(b - 16) / 8] & (1 << (b % 8))) == 0 ? 0xffffdfa1 : leaf);
      }
  }

  void list(GuiGraphicsExtractor g) {
    int w = left - 12, h = stride(), limit = bottom - 21;
    HarbourUI.panel(
        g, 8, top + 3, left - 16, 17, input.isFocused() ? TEAL : 0xff2b5266, 0xff071a28);
    double position = scrollPosition();
    g.enableScissor(5, top + 23, left - 4, limit);
    for (int j = 0; j < rows.size(); j++) {
      int y = top + 24 + (int) Math.round((j - position) * h);
      if (y + h <= top + 23 || y >= limit) continue;
      var data = rows.get(j);
      int n = j;
      var hit =
          new Hit(
              7,
              Math.max(y, top + 23),
              w - 2,
              Math.min(limit, y + h - 2) - Math.max(y, top + 23),
              () -> pick(n));
      hits.add(hit);
      boolean chosen = j == selected, hover = hit.has(mx, my);
      HarbourUI.panel(
          g,
          7,
          y,
          w - 2,
          h - 3,
          chosen ? 0xff42bcaf : hover ? 0xff396881 : 0xff183c4d,
          chosen ? 0xff124852 : hover ? 0xff12374b : 0xff0f2a3c);
      if (chosen) g.fill(8, y + 3, 10, y + h - 6, TEAL);
      int center = y + (h - 3) / 2;
      thumb(g, data, 14, center - 8);
      g.text(font, fit(data[1], w - 33), 35, center - 10, chosen ? 0xffc4fff2 : PAPER, false);
      String area = data[3] + " m²";
      String details = area + " · " + tr(data[6]);
      g.text(
          font,
          fit(font.width(details) <= w - 34 ? details : area, w - 32),
          35,
          center + 2,
          chosen ? TEAL : DIM,
          false);
    }
    g.disableScissor();
    if (rows.size() > visibleCount()) {
      int bar = Math.max(4, (limit - top - 23) * visibleCount() / rows.size());
      int yy =
          top + 23 + (int) ((limit - top - 23 - bar) * position / (rows.size() - visibleCount()));
      g.fill(left - 6, yy, left - 5, yy + bar, TEAL);
    }
    if (page > 0 || canNext()) {
      button(g, 7, bottom - 18, w / 4, 15, "‹", false, page == 0 ? null : () -> flip(-1));
      g.centeredText(font, "" + (page + 1), left / 2, bottom - 14, PAPER);
      button(
          g,
          left - 7 - w / 4,
          bottom - 18,
          w / 4,
          15,
          "›",
          false,
          canNext() ? () -> flip(1) : null);
    } else if (!rows.isEmpty()) {
      g.centeredText(font, (selected + 1) + " / " + rows.size(), left / 2, bottom - 14, DIM);
    }
  }

  void info(GuiGraphicsExtractor g) {
    if (focus == null) return;
    int x = right + 11, w = left - 23, room = bottom - top;
    int y = top + 9;
    boolean compact = room < 202;
    g.text(font, fit(focus[1], w), x, y, GOLD, false);
    y += compact ? 12 : 16;
    g.text(font, fit("♦ " + tr(focus[9]), w), x, y, TEAL, false);
    y += compact ? 13 : 19;
    g.fill(x, y - 4, x + w, y - 3, 0xff255064);
    String[] labels = {tr("area"), tr("altitude"), tr("difficulty"), tr("terrain"), tr("biomes")};
    String[] values = {
      focus[3] + " m² · " + tr(focus[8]),
      "Y " + focus[4] + " – " + focus[5],
      tr(focus[7]),
      tr(focus[6]) + " · " + tr("ocean"),
      String.join(
          ", ",
          Arrays.stream(focus[2].split(","))
              .map(id -> Component.translatable("biome.minecraft." + id).getString())
              .toList())
    };
    for (int j = 0; j < values.length; j++) {
      if (y + 10 >= bottom) break;
      if (!compact) {
        g.text(font, fit(labels[j], w), x, y + 3, DIM, false);
        y += 15;
      }
      int lines = 0;
      for (var line : font.split(Component.literal(values[j]), w)) {
        if (y + 10 >= bottom) break;
        g.text(font, line, x, y + 1, j == 2 ? TEAL : PAPER);
        y += 10;
        if (++lines >= 2 && j < 4) break;
      }
      y += compact ? 3 : Math.clamp((room - 185) / 6, 4, 14);
    }
  }

  void admin(GuiGraphicsExtractor g) {
    int w = left - 12;
    if (!settings.isEmpty()) {
      int k = 0;
      for (var part : settings.split(" ")) {
        String[] a = part.split("=");
        if (a.length != 2) continue;
        String action = settings.contains("pvp=") ? "protection" : "settings";
        int h = Math.max(11, (bottom - top) / 12);
        button(
            g,
            6,
            top + k++ * h,
            w,
            h - 1,
            (a[1].equals("true") ? "✓ " : "× ") + a[0].replace("one-time-teleport.", ""),
            false,
            () ->
                confirm(
                    a[0],
                    () ->
                        Link.send(
                            "STARTER",
                            action,
                            a[0],
                            a[1].equals("true") ? "false" : "true",
                            "confirm")));
      }
      button(g, 6, bottom - 13, w, 13, tr("back"), false, () -> settings = "");
      return;
    }
    int h = Math.min(23, (bottom - top) / 8), k = 0;
    for (String op :
        List.of(
            "select", "current", "spawn", "harbor", "tp", "protection", "settings", "clearLobby")) {
      button(
          g,
          6,
          top + h * k++,
          w,
          h - 1,
          tr(op),
          op.equals("select"),
          () -> {
            switch (op) {
              case "select" -> change(3);
              case "current" -> confirm(tr("current"), () -> Link.send("STARTER", "set"));
              case "spawn", "harbor" -> Link.send("STARTER", op, "set");
              case "clearLobby" ->
                  confirm(tr("clearLobby"), () -> Link.send("STARTER", "clear", "confirm"));
              default -> Link.send("STARTER", op);
            }
          });
    }
  }

  void actions(GuiGraphicsExtractor g) {
    int y = height - 25, w = (width - 12) / 4;
    button(g, 5, y, w - 2, 19, tr("back"), false, mode == 3 ? () -> change(2) : this::onClose);
    if (mode == 0 || mode == 3) {
      button(
          g,
          5 + w,
          y,
          w - 2,
          19,
          tr("random"),
          false,
          () -> {
            index[3] = 3;
            page = 0;
            salt = new Random().nextInt();
            load();
          });
      button(g, 5 + w * 2, y, w - 2, 19, tr("refresh"), false, this::load);
      button(
          g,
          5 + w * 3,
          y,
          w - 2,
          19,
          tr(mode == 3 ? "starter" : approval ? "request" : "claim"),
          true,
          focus == null || !textureReady || awaitClaim || debounce > 0 ? null : this::primary);
    } else if (mode == 1) {
      boolean has = Link.trip.size() == 10;
      button(
          g,
          5 + w,
          y,
          w - 2,
          19,
          tr("sail"),
          true,
          has
              ? () -> {
                Link.send("JOURNEY", "sail");
                mc.gui.setScreen(null);
              }
              : null);
      button(
          g,
          5 + w * 2,
          y,
          w - 2,
          19,
          tr("track"),
          has && Boolean.parseBoolean(Link.trip.get(5)),
          has ? () -> Link.send("JOURNEY", "track") : null);
      button(
          g,
          5 + w * 3,
          y,
          w - 2,
          19,
          tr("travel"),
          false,
          has && focus != null && textureReady && Link.trip.get(6).isEmpty()
              ? this::primary
              : null);
    } else {
      if (Link.prepare && settings.isEmpty())
        button(
            g,
            5 + w,
            y,
            w * 2 - 2,
            19,
            tr("prepare"),
            true,
            () -> confirm(tr("prepareConfirm"), () -> Link.send("STARTER", "prepare")));
      button(g, 5 + w * 3, y, w - 2, 19, tr("refresh"), false, this::load);
    }
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    this.mx = mx;
    this.my = my;
    hits.clear();
    HarbourUI.backdrop(g, width, height);
    g.fill(0, 0, width, 23, 0xff092233);
    g.fill(6, 22, width - 6, 23, 0xff245563);
    g.centeredText(
        font,
        tr(mode == 0 ? "choose" : mode == 1 ? "journey" : "starter").toUpperCase(Locale.ROOT),
        width / 2,
        8,
        TEAL);
    if (width > 426) {
      g.blit(HarbourUI.ISLAND, 7, 3, 23, 19, 0, 1, 0, 1);
      g.text(font, "A R C H I P E L A G O", 29, 8, PAPER, false);
    }
    button(g, width - 42, 4, 36, 15, animate ? "FX +" : "FX –", false, () -> animate = !animate);
    HarbourUI.panel(g, 5, top, left - 9, bottom - top, 0xff224458, SEA);
    HarbourUI.panel(g, right + 4, top, left - 9, bottom - top, 0xff224458, SEA);
    if (mode == 0 || mode == 3) {
      int w = (width - 10) / 5;
      for (int k = 0; k < 4; k++) {
        int n = k;
        button(
            g,
            5 + k * w,
            26,
            w - 2,
            16,
            choice(k).isEmpty() ? tr(filters[k]) : tr(choice(k)),
            index[k] != 0,
            () -> {
              index[n] = (index[n] + 1) % choices[n].length;
              page = 0;
              load();
            });
      }
      button(
          g,
          5 + w * 4,
          26,
          w - 2,
          16,
          tr("reset"),
          false,
          () -> {
            Arrays.fill(index, 0);
            input.setValue("");
            page = debounce = 0;
            load();
          });
      list(g);
    } else if (mode == 2) {
      g.centeredText(font, fit(message, width - 18), width / 2, 30, DIM);
      admin(g);
    } else if (Link.trip.size() == 10) {
      var t = Link.trip;
      g.centeredText(font, fit(direction(), width - 10), width / 2, 29, GOLD);
      int y = top + 10;
      for (String text :
          List.of(
              t.get(4).equals("true") ? tr("COMPLETED") : tr("journey"),
              tr(t.get(3)),
              t.get(6).equals(t.get(3)) ? "" : t.get(6).isEmpty() ? tr("warning") : tr(t.get(6)))) {
        for (var line : font.split(Component.literal(text), left - 21)) {
          if (y + 10 < bottom) g.text(font, line, 12, y, TEAL);
          y += 11;
        }
        y += 7;
      }
    }
    map(g);
    info(g);
    actions(g);
    if (mode != 2 && !message.isEmpty())
      g.centeredText(font, fit(message, width - 10), width / 2, height - 37, GOLD);
    else if (focus != null)
      g.centeredText(
          font,
          fit(
              (rows.size() > 1 ? "←  →  " + tr("browse") + "    ·    " : "") + tr("hint"),
              width - 8),
          width / 2,
          height - 37,
          DIM);
    super.extractRenderState(g, mx, my, delta);
  }
}
