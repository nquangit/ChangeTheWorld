package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.MontoyaApi;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.*;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class WorkspaceTest {
  @Test
  void applyBuildsAndActivatesConfigurationOffEdtThenCallsBackOnEdt() throws Exception {
    Workspace work = new Workspace(mock(MontoyaApi.class, RETURNS_DEEP_STUBS));
    CountDownLatch done = new CountDownLatch(1);
    AtomicBoolean builtOnEdt = new AtomicBoolean(true), callbackOnEdt = new AtomicBoolean();
    Rule rule = CoreTest.rule();
    try {
      SwingUtilities.invokeAndWait(
          () ->
              work.apply(
                  () -> {
                    builtOnEdt.set(SwingUtilities.isEventDispatchThread());
                    return new Configuration(2, true, false, List.of(rule));
                  },
                  applied -> {
                    callbackOnEdt.set(SwingUtilities.isEventDispatchThread());
                    done.countDown();
                  },
                  error -> fail(error)));

      assertTimeoutPreemptively(Duration.ofSeconds(3), () -> done.await());
      assertFalse(builtOnEdt.get());
      assertTrue(callbackOnEdt.get());
      assertEquals(List.of(rule), work.engine.configuration().rules());
    } finally {
      work.close();
    }
  }

  @Test
  void applyLeavesCurrentConfigurationUntouchedWhenValidationFails() throws Exception {
    Workspace work = new Workspace(mock(MontoyaApi.class, RETURNS_DEEP_STUBS));
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<String> error = new AtomicReference<>();
    try {
      work.apply(
          () -> {
            throw new IllegalArgumentException("invalid rule");
          },
          ignored -> fail("invalid configuration was activated"),
          message -> {
            error.set(message);
            done.countDown();
          });

      assertTimeoutPreemptively(Duration.ofSeconds(3), () -> done.await());
      assertEquals("invalid rule", error.get());
      assertTrue(work.engine.configuration().rules().isEmpty());
    } finally {
      work.close();
    }
  }

  @Test
  void applyReportsStackOverflowInsteadOfLeavingTheUiLocked() throws Exception {
    Workspace work = new Workspace(mock(MontoyaApi.class, RETURNS_DEEP_STUBS));
    CountDownLatch done = new CountDownLatch(1);
    try {
      work.apply(
          () -> {
            throw new StackOverflowError();
          },
          ignored -> fail("configuration was activated"),
          message -> done.countDown());
      assertTimeoutPreemptively(Duration.ofSeconds(3), () -> done.await());
    } finally {
      work.close();
    }
  }

  @Test
  void applyDoesNotCallBackAfterWorkspaceIsClosed() throws Exception {
    Workspace work = new Workspace(mock(MontoyaApi.class, RETURNS_DEEP_STUBS));
    AtomicInteger callbacks = new AtomicInteger();
    work.close();

    work.apply(
        Configuration::empty,
        ignored -> callbacks.incrementAndGet(),
        ignored -> callbacks.incrementAndGet());
    SwingUtilities.invokeAndWait(() -> {});

    assertEquals(0, callbacks.get());
  }

  @Test
  void diagnosticsVersionChangesOnlyWhenAnEventIsRecorded() {
    Diagnostics diagnostics = new Diagnostics(mock(burp.api.montoya.logging.Logging.class));
    long initial = diagnostics.version();

    assertEquals(initial, diagnostics.version());
    diagnostics.message("saved", false);

    assertTrue(diagnostics.version() > initial);
    long afterMessage = diagnostics.version();
    diagnostics.record(CoreTest.rule(), CoreTest.request("GET", "x.test", 443, "/"), true, null);
    assertTrue(diagnostics.version() > afterMessage);
  }
}
