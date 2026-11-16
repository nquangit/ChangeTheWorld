package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import java.awt.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.jupiter.api.Test;

class UiTest {
  @Test
  void edtDraftSaveAndGlobalSwitch() throws Exception {
    MontoyaApi api = mock(MontoyaApi.class, RETURNS_DEEP_STUBS);
    HttpResponseEditor editor = mock(HttpResponseEditor.class);
    when(editor.uiComponent()).thenReturn(new JPanel());
    when(api.userInterface().createHttpResponseEditor()).thenReturn(editor);
    when(api.userInterface().currentEditorFont())
        .thenReturn(new Font(Font.MONOSPACED, Font.PLAIN, 12));
    Workspace work = new Workspace(api);
    AtomicReference<MainPanel> panel = new AtomicReference<>();
    try (var factory = mockStatic(HttpResponse.class)) {
      // Static mocks are per thread; factory must be installed on the EDT too.
      SwingUtilities.invokeAndWait(
          () -> {
            try (var onEdt = mockStatic(HttpResponse.class);
                var bytesFactory = mockStatic(ByteArray.class)) {
              ByteArray bytes = mock(ByteArray.class);
              bytesFactory.when(() -> ByteArray.byteArray(any(byte[].class))).thenReturn(bytes);
              onEdt
                  .when(() -> HttpResponse.httpResponse(any(ByteArray.class)))
                  .thenReturn(mock(HttpResponse.class));
              MainPanel p = new MainPanel(work);
              panel.set(p);
              p.newDraft(CoreTest.rule());
              find(p, JButton.class, "Save").doClick();
              assertEquals(1, work.engine.configuration().rules().size());
              find(p, JCheckBox.class, "Enable overrides").doClick();
              assertFalse(work.engine.configuration().enabled());
              p.close();
            }
          });
    } finally {
      work.close();
    }
  }

  private static <T extends AbstractButton> T find(Container root, Class<T> type, String label) {
    for (Component c : root.getComponents()) {
      if (type.isInstance(c) && label.equals(((AbstractButton) c).getText())) return type.cast(c);
      if (c instanceof Container container) {
        T found = find(container, type, label);
        if (found != null) return found;
      }
    }
    return null;
  }
}
