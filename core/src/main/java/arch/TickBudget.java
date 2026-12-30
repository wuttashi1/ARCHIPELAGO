package arch;

/** Measured tick cadence works on Spigot too. All samples are taken on the primary thread. */
public final class TickBudget {
  public static final int MAX = 12;
  private final long[] ticks = new long[20];
  private int index, samples, stable;
  private long last;
  private volatile int permits = 1;
  private double tps = 20;

  public void checkpoint() throws java.io.InterruptedIOException {
    try {
      while (permits == 0) Thread.sleep(120);
      if (permits < 4) Thread.sleep(2);
      if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new java.io.InterruptedIOException();
    }
  }

  public int permits() {
    return permits;
  }

  public double tps() {
    return tps;
  }

  public void tick(long now, double mspt) {
    long gap = now - last, old = ticks[index];
    ticks[index] = now;
    index = (index + 1) % ticks.length;
    last = now;
    if (samples < 20) samples++;
    else if (now > old) tps = Math.min(20.0, 20e9 / (now - old));
    if ((samples > 1 && gap >= 110_000_000L) || tps < 19.2 || mspt >= 48) {
      permits = 0;
      stable = 0;
    } else if (tps < 19.65 || mspt >= 43) {
      permits = Math.min(permits, 1);
      stable = 0;
    } else if (tps < 19.85 || mspt >= 37) {
      permits = Math.min(permits, 3);
      if (permits == 0 && ++stable >= 60) {
        permits = 1;
        stable = 0;
      }
    } else if (++stable >= (permits == 0 ? 60 : 30)) {
      permits = Math.min(MAX, permits + 1);
      stable = 0;
    }
  }
}
