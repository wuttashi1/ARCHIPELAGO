package arch;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/**
 * Disk-only worker output, never a network message. One independent frame per destination chunk.
 */
public final class Strata {
  public static final int MAGIC = 0x564f4c35, HEIGHT = 384, LIMIT = 512 * 1024;

  public static int side(int n) {
    return (n + 15) / 16;
  }

  public static int index(int x, int y, int z) {
    return ((y + 64) << 8) | ((z & 15) << 4) | (x & 15);
  }

  public static int biome(int x, int y, int z) {
    return (((y + 64) >> 2) << 4) | ((z & 12)) | ((x & 15) >> 2);
  }

  public final short[] blocks = new short[256 * HEIGHT];
  public final short[] zones = new short[16 * HEIGHT / 4];
  public final byte[] original = new byte[256];

  public byte[] encode() throws IOException {
    var buf = new ByteArrayOutputStream();
    Deflater d = new Deflater(2);
    try (var out =
        new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(buf, d)))) {
      out.write(original);
      for (short v : blocks) out.writeShort(v);
      for (short v : zones) out.writeShort(v);
    } finally {
      d.end();
    }
    return buf.toByteArray();
  }

  public static Strata read(byte[] bytes, int states, int biomes) throws IOException {
    if (bytes.length < 1 || bytes.length > LIMIT) throw new IOException("Volume length");
    Strata result = new Strata();
    try (var in =
        new DataInputStream(
            new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes))))) {
      in.readFully(result.original);
      for (int i = 0; i < result.blocks.length; i++) {
        short id = in.readShort();
        if (id < 0 || id >= states) throw new IOException("Block palette");
        result.blocks[i] = id;
      }
      for (int i = 0; i < result.zones.length; i++) {
        short id = in.readShort();
        if (id < 0 || id >= biomes) throw new IOException("Biome palette");
        result.zones[i] = id;
      }
      if (in.read() != -1) throw new IOException("Trailing volume data");
    }
    return result;
  }
}
