package arch.client;

import arch.CoastChart;
import java.io.IOException;

final class ChartArt {
  static final int SIZE = CoastChart.SIZE, N = CoastChart.N;

  static int[] render(String chart) throws IOException {
    return CoastChart.render(chart);
  }
}
