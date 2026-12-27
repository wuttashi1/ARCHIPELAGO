package arch;

import java.io.IOException;
import java.util.Arrays;

/**
 * Cartographic rendering of the transmitted surface. The bathymetric bands are distance to land,
 * never an estimate of actual sea depth.
 */
public final class CoastChart {
  public static final int PAD = 20, N = Survey.LOD + PAD * 2, SIZE = N * 2;
  static final int[] LAND = {
    0, 0x88be55, 0xffdb94, 0x9ea698, 0xf5f8ee, 0x26825a, 0xac814e, 0x9d4937, 0x585666, 0xbd5261,
    0x32b4ad, 0x695856, 0x639ec0, 0xdb8355, 0xa6c967, 0xe9fac6
  };
  static final int[] TIDE = {
    0xc6ffeb, 0x65e5c4, 0x35ccba, 0x26b4b1, 0x219ca6, 0x198599, 0x15748b, 0x136580, 0x105875,
    0x11516b, 0x114962, 0x0e425b, 0x0d4059, 0x0d3d56, 0x0c3a53
  };

  static int ink(int color, int brightness) {
    int r = Math.clamp((color >> 16) * brightness / 100, 0, 255);
    int g = Math.clamp(((color >> 8) & 255) * brightness / 100, 0, 255);
    int b = Math.clamp((color & 255) * brightness / 100, 0, 255);
    return 0xff000000 | r << 16 | g << 8 | b;
  }

  public static int[] render(String chart) throws IOException {
    byte[] source = Survey.samples(chart);
    int[] samples = new int[N * N], dist = new int[N * N];
    Arrays.fill(dist, 999);
    for (int y = 0; y < Survey.LOD; y++)
      for (int x = 0; x < Survey.LOD; x++) {
        int i = (y + PAD) * N + x + PAD;
        samples[i] = source[y * Survey.LOD + x] & 255;
        if (samples[i] >> 3 != 0) dist[i] = 0;
      }
    // Chamfer distance on the padded survey gives continuous surf around bays and holes.
    for (int step : new int[] {1, -1}) {
      int end = step == 1 ? dist.length - N - 1 : N;
      for (int i = step == 1 ? N + 1 : dist.length - N - 2; i != end; i += step) {
        int near = Math.min(dist[i - step], dist[i - step * N]) + 3;
        int diag = Math.min(dist[i - step * N - 1], dist[i - step * N + 1]) + 4;
        dist[i] = Math.min(dist[i], Math.min(near, diag));
      }
    }
    int[] out = new int[SIZE * SIZE];
    for (int y = 1; y < SIZE - 1; y++)
      for (int x = 1; x < SIZE - 1; x++) {
        int i = (y / 2) * N + x / 2, c = samples[i], type = c >> 3, k = y * SIZE + x;
        int grain = (x * 331 + (y * 7919) ^ (x * y * 17)) & 7;
        if (type != 0) {
          int shade = (c & 7) - 4;
          int light = 98 + shade * 11 + grain;
          if (type == 5) light += ((x >> 2) ^ (y >> 2)) % 3 * 6;
          if ((x % 2 == 0 && dist[i - 1] > 0) || (y % 2 == 0 && dist[i - N] > 0)) light += 26;
          if ((x % 2 == 1 && dist[i + 1] > 0) || (y % 2 == 1 && dist[i + N] > 0)) light -= 36;
          if ((y & 1) == 0 && (c & 7) > 4) light += 8;
          out[k] = ink(LAND[type], light);
        } else if (dist[i] < 45 && i > N && i < dist.length - N - 1) {
          int j = (x % 2 == 0 ? -1 : 1), l = (y % 2 == 0 ? -N : N);
          int d = (4 * dist[i] + dist[i + j] + dist[i + l]) / 6;
          int band = Math.clamp((d - 1) / 3, 0, TIDE.length - 1);
          int light = 96 + grain;
          if (d == 8 || d == 17 || d == 28) light += 12;
          if (d > 4 && ((x / 6) ^ y * 433) % 61 == 0) light += 25;
          if (i > 2 * N + 1 && dist[i - N * 2 - 1] == 0) light -= 20;
          int a = Math.clamp((44 - d) * 25, 0, 255);
          out[k] = (ink(TIDE[band], light) & 0xffffff) | (a << 24);
        }
      }
    return out;
  }
}
