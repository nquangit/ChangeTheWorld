package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.ContextMenuEvent;
import java.util.List;
import javax.swing.*;
import org.junit.jupiter.api.Test;

class TrafficMenuTest {
  @Test
  void trafficDraftUsesEverySchema3RequestField() {
    Rule draft =
        TrafficMenu.draft(
            new Rule.Request("http", "example.test", 8080, "PATCH", "/x?q=1"),
            null,
            "body",
            "text/plain");

    assertEquals("http", draft.protocol());
    assertEquals("example.test", draft.host());
    assertEquals(Rule.HostMode.EXACT, draft.hostMode());
    assertEquals("8080", draft.ports());
    assertEquals("PATCH", draft.methods());
    assertEquals("/x?q=1", draft.path());
    assertEquals(Rule.PathMode.EXACT, draft.pathMode());
    assertTrue(draft.matchQuery());
    assertEquals(java.util.List.of(), draft.conditions());
  }

  @Test
  void menuTestsFirstSelectedRequestEvenWithoutResponse() {
    Workspace work = mock(Workspace.class);
    MainPanel panel = mock(MainPanel.class);
    HttpRequest request = mock(HttpRequest.class);
    HttpRequestResponse selected = mock(HttpRequestResponse.class);
    when(selected.request()).thenReturn(request);
    when(selected.response()).thenReturn(null);
    ContextMenuEvent event = mock(ContextMenuEvent.class);
    when(event.selectedRequestResponses()).thenReturn(List.of(selected));

    JMenu menu = (JMenu) new TrafficMenu(work, panel).provideMenuItems(event).getFirst();
    JMenuItem item = menu.getItem(menu.getItemCount() - 1);
    assertEquals("Test rules against this request", item.getText());
    item.doClick();

    verify(panel).testRequest(request);
  }
}
