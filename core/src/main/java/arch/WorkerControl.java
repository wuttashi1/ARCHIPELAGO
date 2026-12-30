package arch;

import java.io.*;
import java.nio.file.*;

/** Per-job heartbeat. A missing controller must never make the generator run flat out. */
public final class WorkerControl {
  final Path path;

  public WorkerControl(Path folder) {
    path = folder.resolve("pace");
  }

  public void signal(int permits) throws IOException {
    if (permits < 0 || permits > TickBudget.MAX) throw new IOException("Invalid pace");
    var tmp = path.resolveSibling("pace.tmp");
    Files.writeString(tmp, permits + " " + System.currentTimeMillis());
    Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
  }

  public int poll() throws IOException {
    var fields = Files.readString(path).split(" ");
    if (fields.length != 2) throw new IOException("Invalid heartbeat");
    int permits = Integer.parseInt(fields[0]);
    long age = System.currentTimeMillis() - Long.parseLong(fields[1]);
    if (age > 60000 || permits < 0 || permits > TickBudget.MAX)
      throw new IOException("Generator controller lost");
    return age > 3000 ? 0 : permits;
  }

  public void await() throws IOException {
    try {
      int pace;
      while ((pace = poll()) == 0) Thread.sleep(150);
      if (pace <= 3) Thread.sleep(4);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new InterruptedIOException();
    }
  }
}
