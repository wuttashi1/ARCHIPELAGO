import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

class IslandIcon {
  static final BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
  static final Graphics2D g = img.createGraphics();

  static void box(int color, int x, int y, int w, int h) {
    g.setColor(new Color(color));
    g.fillRect(x, y, w, h);
  }

  static void shape(int color, int... points) {
    Polygon p = new Polygon();
    for (int i = 0; i < points.length; i += 2) p.addPoint(points[i], points[i + 1]);
    g.setColor(new Color(color));
    g.fillPolygon(p);
  }

  static void star(int x, int y) {
    box(0xffedbb, x - 2, y, 5, 1);
    box(0xffedbb, x, y - 2, 1, 5);
  }

  public static void main(String[] args) throws Exception {
    g.setClip(new java.awt.geom.RoundRectangle2D.Float(0, 0, 64, 64, 15, 15));
    int[] bands = {0x09233e, 0x113454, 0x185070, 0x27758c, 0x4ea2ab, 0xf6ac70};
    for (int i = 0; i < bands.length; i++) box(bands[i], 0, i * 6, 64, 6);
    g.setColor(new Color(0xffda84));
    g.fillOval(30, 12, 24, 24);
    box(0xffb661, 28, 27, 30, 3);
    box(0xf88554, 24, 32, 34, 2);
    star(9, 17);
    star(32, 7);
    star(56, 9);
    box(0xf1edbc, 13, 7, 2, 2);
    box(0x074664, 0, 35, 64, 29);
    box(0x11949f, 0, 36, 64, 6);
    box(0x117587, 0, 49, 64, 5);
    for (int y = 36; y <= 60; y += 4)
      for (int x = 0; x < 64; x += 17) box(y < 42 ? 0xffdb94 : 0x50cfc3, x + y * 3 % 13, y, 8, 1);
    shape(0x082b44, 3, 47, 19, 40, 36, 39, 58, 47, 49, 51, 17, 51);
    shape(0xffbb60, 5, 46, 19, 40, 36, 39, 55, 46, 48, 48, 16, 48);
    shape(0xffe6a1, 11, 45, 21, 40, 37, 40, 48, 45);
    shape(0x083344, 12, 42, 20, 37, 34, 36, 42, 40, 49, 43, 23, 43);
    shape(0x062b3e, 22, 42, 19, 35, 19, 28, 23, 20, 27, 20, 24, 29, 25, 36, 30, 42);
    box(0xb86737, 22, 28, 2, 8);
    box(0xf49c42, 24, 36, 2, 4);
    shape(
        0x062b3e, 24, 19, 17, 12, 10, 12, 5, 17, 16, 16, 8, 21, 5, 29, 16, 23, 13, 32, 25, 22, 29,
        31, 31, 27, 30, 22, 42, 25, 38, 19, 30, 17, 36, 11, 28, 12);
    shape(
        0x22b594, 24, 18, 16, 10, 9, 11, 4, 16, 15, 14, 22, 19, 12, 18, 6, 23, 4, 28, 14, 22, 23,
        20, 17, 24, 15, 29, 25, 21, 29, 27, 28, 20, 40, 23, 36, 18, 28, 17, 35, 10, 29, 10);
    shape(0x80e4a5, 21, 15, 15, 10, 9, 11, 6, 14, 14, 12);
    shape(0x80e4a5, 26, 17, 29, 10, 36, 9, 32, 12);
    box(0x95ead2, 37, 39, 4, 2);
    box(0x30a37a, 40, 40, 5, 2);
    box(0x81eee1, 17, 52, 30, 2);
    box(0x2fbfb6, 26, 56, 15, 2);
    box(0x2fbfb6, 13, 59, 8, 1);
    ImageIO.write(img, "PNG", new File(args[0]));
  }
}
