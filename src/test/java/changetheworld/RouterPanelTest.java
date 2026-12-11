package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.MontoyaApi;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.jupiter.api.Test;

class RouterPanelTest {
  @Test
  void targetFieldKeepsOmittedParts() {
    assertEquals(new RouterPanel.Target("", "", 0), RouterPanel.parseTarget(""));
    assertEquals(new RouterPanel.Target("https", "", 0), RouterPanel.parseTarget("https://"));
    assertEquals(new RouterPanel.Target("", "uat.example", 0), RouterPanel.parseTarget("uat.example"));
    assertEquals(new RouterPanel.Target("", "", 8443), RouterPanel.parseTarget(":8443"));
    assertEquals(new RouterPanel.Target("https", "uat.example", 8443),
        RouterPanel.parseTarget(" HTTPS://uat.example:8443/ "));
    for (String bad : List.of("ftp://x", "x:port", "x:0", "x:70000", "x/path", "a b", "u@x"))
      assertThrows(IllegalArgumentException.class, () -> RouterPanel.parseTarget(bad), bad);
    for (String text : List.of("", "https://", "uat.example", ":8443", "http://h:81")) {
      RouterPanel.Target t = RouterPanel.parseTarget(text);
      assertEquals(text, RouterPanel.formatTarget(t.scheme(), t.host(), t.port()));
    }
  }

  @Test
  void addRouteSavesToActiveProfile() throws Exception {
    Workspace work = new Workspace(mock(MontoyaApi.class, RETURNS_DEEP_STUBS));
    AtomicReference<Throwable> failure = new AtomicReference<>();
    try {
      SwingUtilities.invokeAndWait(() -> {
        try {
          RouterPanel panel = new RouterPanel(work);
          panel.addRoute(Route.of("API", "api.test", "https", "uat.test", 0));
          assertEquals("API", work.router.config().routes().getLast().name());
          panel.reload();
        } catch (Throwable t) {
          failure.set(t);
        }
      });
    } finally {
      work.close();
    }
    if (failure.get() != null) throw new AssertionError(failure.get());
  }
}
