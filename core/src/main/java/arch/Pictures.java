package arch;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.*;

public final class Pictures {
  public static final int CAP = 2 * 1024 * 1024;

  public static BufferedImage decode(byte[] b) throws IOException {
    if (b.length < 12 || b.length > 16 * 1024 * 1024) throw new IOException();
    try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(b))) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw new IOException();
      ImageReader r = readers.next();
      try {
        if (!Set.of("png", "jpeg").contains(r.getFormatName().toLowerCase(Locale.ROOT)))
          throw new IOException();
        r.setInput(in, true, true);
        int w = r.getWidth(0), h = r.getHeight(0);
        if (w < 1 || h < 1 || w > 8192 || h > 8192 || (long) w * h > 16000000)
          throw new IOException();
        return r.read(0);
      } finally {
        r.dispose();
      }
    }
  }

  public static BufferedImage fit(BufferedImage src, int size) {
    double k = Math.min(1, size / (double) Math.max(src.getWidth(), src.getHeight()));
    var out =
        new BufferedImage(
            Math.max(1, (int) (src.getWidth() * k)),
            Math.max(1, (int) (src.getHeight() * k)),
            BufferedImage.TYPE_INT_RGB);
    var g = out.createGraphics();
    g.setRenderingHint(
        RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    g.drawImage(src, 0, 0, out.getWidth(), out.getHeight(), null);
    g.dispose();
    return out;
  }

  public static byte[] encode(BufferedImage src, boolean jpg, float quality) throws IOException {
    var buf = new ByteArrayOutputStream();
    var w = ImageIO.getImageWritersByFormatName(jpg ? "jpeg" : "png").next();
    try (var out = new MemoryCacheImageOutputStream(buf)) {
      w.setOutput(out);
      var p = w.getDefaultWriteParam();
      if (jpg) {
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(quality);
      }
      w.write(null, new IIOImage(src, null, null), p);
    } finally {
      w.dispose();
    }
    return buf.toByteArray();
  }

  public static class Upload {
    final String digest;
    final int size;
    final ByteArrayOutputStream data = new ByteArrayOutputStream();
    final long until = System.currentTimeMillis() + 90000;
    int n;

    public Upload(int size, String digest) {
      if (size < 12 || size > CAP || !digest.matches("[a-f0-9]{64}"))
        throw new IllegalArgumentException();
      this.size = size;
      this.digest = digest;
    }

    public byte[] add(int index, String chunk) {
      if (until < System.currentTimeMillis()
          || n != index
          || chunk.length() > 16384
          || index >= 180) throw new IllegalArgumentException();
      byte[] part = Base64.getDecoder().decode(chunk);
      if (part.length == 0 || data.size() + part.length > size)
        throw new IllegalArgumentException();
      data.writeBytes(part);
      n++;
      if (data.size() != size) return null;
      var bytes = data.toByteArray();
      if (!Spec.hash(bytes).equals(digest)) throw new IllegalArgumentException();
      return bytes;
    }

    public boolean expired() {
      return until < System.currentTimeMillis();
    }
  }
}
