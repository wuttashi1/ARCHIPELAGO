package arch;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class TickBudgetTest {
  final TickBudget budget = new TickBudget();
  long now = 1;

  void sample(int count, int interval, int mspt) {
    for (int i = 0; i < count; i++) budget.tick(now += interval * 1000000L, mspt);
  }

  @Test
  void throttlePauseAndRecover() {
    sample(500, 50, 12);
    assertEquals(TickBudget.MAX, budget.permits());
    sample(1, 50, 40);
    assertEquals(3, budget.permits());
    sample(1, 50, 44);
    assertEquals(1, budget.permits());
    sample(1, 50, 49);
    assertEquals(0, budget.permits());
    sample(59, 50, 12);
    assertEquals(0, budget.permits());
    sample(1, 50, 12);
    assertEquals(1, budget.permits());
    sample(400, 50, 12);
    assertEquals(TickBudget.MAX, budget.permits());
  }

  @Test
  void cadenceFallbackAndHysteresis() {
    sample(400, 50, 0);
    sample(20, 54, 0);
    assertTrue(budget.tps() < 19);
    assertEquals(0, budget.permits());
    sample(40, 50, 0);
    sample(20, 52, 0);
    sample(30, 50, 0);
    assertEquals(0, budget.permits());
    sample(100, 50, 0);
    assertTrue(budget.permits() > 0);
    sample(1, 180, 0);
    assertEquals(0, budget.permits());
  }

  @Test
  void heartbeatFailsClosed(@TempDir Path temp) throws Exception {
    var gate = new WorkerControl(temp);
    assertThrows(IOException.class, gate::poll);
    gate.signal(8);
    assertEquals(8, gate.poll());
    gate.signal(0);
    assertEquals(0, gate.poll());
    assertThrows(IOException.class, () -> gate.signal(13));
    Files.writeString(temp.resolve("pace"), "5 " + (System.currentTimeMillis() - 5000));
    assertEquals(0, gate.poll());
    Files.writeString(temp.resolve("pace"), "8 1");
    assertThrows(IOException.class, gate::poll);
  }
}
