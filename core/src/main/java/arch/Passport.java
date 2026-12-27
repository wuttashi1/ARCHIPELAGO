package arch;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.time.*;
import java.util.*;

public final class Passport {
  public enum Style {
    CARTOGRAPHIC,
    EXPEDITION,
    OBSIDIAN,
    OCEANIC,
    BIOME,
    POSTCARD,
    LEGENDARY
  }

  public enum Edition {
    FOUNDATION,
    DEVELOPMENT,
    SETTLEMENT,
    ANNIVERSARY,
    CURRENT
  }

  public static final int[][] SIZES = {
    {1080, 1350}, {1080, 1920}, {1080, 1080}, {1920, 1080}, {2480, 3508}
  };

  public record Data(
      String title,
      String owner,
      String id,
      String date,
      String emblem,
      String info,
      String motto,
      Spec spec,
      boolean draft) {}

  public record Layout(
      Style style,
      Edition edition,
      int format,
      double zoom,
      double align,
      int accent,
      boolean details,
      boolean serif,
      boolean frame,
      boolean compare) {}

  private static final java.util.Map<java.util.UUID, BufferedImage> maps =
      java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());

  public static synchronized void remember(Spec s, int[] pixels) {
    int n = (int) Math.sqrt(pixels.length);
    BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
    img.setRGB(0, 0, n, n, pixels, 0, n);
    if (maps.size() >= 128) maps.remove(maps.keySet().iterator().next());
    maps.put(s.id(), img);
  }

  public static BufferedImage map(Spec s, int size) {
    return maps.get(s.id());
  }

  private static void text(
      Graphics2D g, String value, int x, int y, int w, int size, boolean serif) {
    String family = serif ? "Serif" : "SansSerif";
    g.setFont(new Font(family, Font.BOLD, size));
    while (g.getFontMetrics().stringWidth(value) > w && size > 13)
      g.setFont(new Font(family, Font.BOLD, --size));
    while (g.getFontMetrics().stringWidth(value) > w && value.length() > 3)
      value = value.substring(0, value.length() - 2) + "…";
    g.drawString(value, x, y);
  }

  static void picture(Graphics2D g, BufferedImage image, int x, int y, int w, int h, Layout l) {
    if (image == null) {
      g.setColor(new Color(0x24465b));
      g.fillRect(x, y, w, h);
      g.setColor(Color.WHITE);
      text(g, "—  НЕТ СНИМКА  /  NO PHOTO", x + w / 9, y + h / 2, w * 7 / 9, 22, false);
      return;
    }
    double k = Math.max((double) w / image.getWidth(), (double) h / image.getHeight()) * l.zoom;
    int a = (int) Math.ceil(image.getWidth() * k), b = (int) Math.ceil(image.getHeight() * k);
    Shape old = g.getClip();
    g.clipRect(x, y, w, h);
    g.drawImage(image, x + (int) ((w - a) * l.align), y + (int) ((h - b) * l.align), a, b, null);
    g.setClip(old);
  }

  public static BufferedImage render(Data d, Layout l, BufferedImage photo, BufferedImage early) {
    return render(d, l, photo, early, null);
  }

  public static BufferedImage render(
      Data d, Layout l, BufferedImage photo, BufferedImage early, BufferedImage head) {
    int w = SIZES[l.format][0], h = SIZES[l.format][1];
    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = out.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    int bg =
        switch (l.style) {
          case CARTOGRAPHIC -> 0xf1eddd;
          case EXPEDITION -> 0xe5cfaa;
          case OBSIDIAN -> 0x17191e;
          case OCEANIC -> 0x062948;
          case BIOME ->
              d.spec == null
                  ? 0x204739
                  : maps.containsKey(d.spec.id())
                      ? maps.get(d.spec.id()).getRGB(16, 16) & 0xffffff
                      : 0x204739;
          case POSTCARD -> 0xfff9ec;
          case LEGENDARY -> 0x271f39;
        };
    Color ink = bg > 0x900000 ? new Color(0x182f3a) : new Color(0xfaf3e4);
    Color accent =
        new Color(
            l.style == Style.LEGENDARY
                ? 0xeabc72
                : l.style == Style.OBSIDIAN ? 0xcad3df : l.accent);
    g.setColor(new Color(bg));
    g.fillRect(0, 0, w, h);
    double scale = Math.min(w, h) / 1080.;
    g.scale(scale, scale);
    w = (int) (w / scale);
    h = (int) (h / scale);
    g.setColor(new Color(ink.getRed(), ink.getGreen(), ink.getBlue(), 26));
    for (int x = 0; x < w; x += 54) g.drawLine(x, 0, x, h);
    for (int y = 0; y < h; y += 54) g.drawLine(0, y, w, y);
    for (int i = 0; i < 32; i++)
      g.draw(new Ellipse2D.Double(w - 470 - i * 17, -220 - i * 10, 450 + i * 30, 420 + i * 22));
    g.setColor(accent);
    g.setStroke(new BasicStroke(3));
    if (l.frame) g.drawRect(25, 25, w - 50, h - 50);
    if (l.style == Style.LEGENDARY)
      for (int x = 50; x < w - 45; x += 32) g.drawLine(x, 34, x + 8, 42);
    g.fillRoundRect(65, 65, 58, 8, 6, 6);
    g.setColor(ink);
    text(
        g,
        "ARCHIPELAGO    /    "
            + (d.draft ? "PREVIEW  •  ПРОЕКТ" : l.edition.name())
            + "    /    "
            + l.style,
        65,
        115,
        w - 130,
        23,
        false);
    text(g, d.title, 60, 213, w - 120, 82, l.serif || l.style == Style.EXPEDITION);
    boolean wide = w > h;
    int mapSize =
        wide
            ? 488
            : switch (l.style) {
              case CARTOGRAPHIC -> 300;
              case POSTCARD -> 152;
              case OCEANIC -> 195;
              default -> 230;
            };
    int pw = wide ? w - mapSize - 177 : w - 130, ph = wide ? h - 410 : h - mapSize - 435;
    int mx = wide ? w - mapSize - 65 : 65, my = wide ? 255 : 290 + ph;
    if (l.compare || l.style == Style.EXPEDITION) {
      picture(g, early, 65, 252, pw / 2 - 6, ph, l);
      picture(g, photo, 71 + pw / 2, 252, pw / 2 - 6, ph, l);
    } else picture(g, photo, 65, 252, pw, ph, l);
    if (d.spec != null) g.drawImage(map(d.spec, 192), mx, my, mapSize, mapSize, null);
    g.setColor(accent);
    g.drawRect(mx, my, mapSize, mapSize);
    g.fillRect(mx - 5, my - 5, 16, 16);
    int tx = wide ? mx : mx + mapSize + 36,
        ty = wide ? my + mapSize + 42 : my + 34,
        tw = w - tx - 62;
    g.setColor(ink);
    if (head != null) {
      g.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
      g.drawImage(head, tx, ty - 31, 40, 40, null);
    }
    text(g, d.owner + "   /   " + d.emblem, tx + (head == null ? 0 : 56), ty, tw - 56, 32, false);
    text(
        g,
        d.date + "    " + (l.compare ? "THEN  &  NOW" : l.edition.name()),
        tx,
        ty + 46,
        tw,
        24,
        false);
    if (l.details) text(g, d.info, tx, ty + 94, tw, 25, false);
    text(g, d.motto, tx, ty + (mapSize < 180 ? 127 : 154), tw, 33, true);
    g.setColor(accent);
    g.drawLine(65, h - 94, w - 65, h - 104);
    g.setColor(ink);
    text(g, "№  " + d.id, 65, h - 60, w - 300, 22, false);
    text(g, "N   ↑    Y 63", w - 230, h - 60, 170, 24, false);
    g.dispose();
    return out;
  }
}
