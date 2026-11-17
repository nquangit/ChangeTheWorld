package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PendingOverridesTest {
  @Test
  void capacityExpiryDuplicateAndSingleConsumption() {
    AtomicLong now = new AtomicLong();
    var pending = new PendingOverrides(1, 100000, 10, now::get);
    Rule r = CoreTest.rule();
    Rule.Request q = new Rule.Request("https", "example.test", 443, "GET", "/");
    assertTrue(pending.put(1, r, q));
    assertFalse(pending.put(1, r, q));
    assertFalse(pending.put(2, r, q));
    now.set(10);
    assertNull(pending.take(1));
    assertTrue(pending.put(2, r, q));
    assertEquals(r, pending.take(2).rule());
    assertNull(pending.take(2));
    assertTrue(pending.put(3, r, q));
    pending.clear();
    assertNull(pending.take(3));
  }

  @Test
  void memoryBudgetRejectsInsteadOfEvictingLiveDecisions() {
    var pending = new PendingOverrides(100, 1, 100, System::nanoTime);
    assertFalse(
        pending.put(
            1, CoreTest.rule(), new Rule.Request("https", "example.test", 443, "GET", "/")));
  }
}
