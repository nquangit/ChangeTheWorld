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
  void saveRefusesWhileInlineEditorIsLoading() throws Exception {
    MontoyaApi api = mock(MontoyaApi.class, RETURNS_DEEP_STUBS);
    HttpResponseEditor editor = mock(HttpResponseEditor.class);
    when(editor.uiComponent()).thenReturn(new JPanel());
    when(api.userInterface().createHttpResponseEditor()).thenReturn(editor);
    when(api.userInterface().currentEditorFont())
        .thenReturn(new Font(Font.MONOSPACED, Font.PLAIN, 12));
    Workspace work = new Workspace(api);
    AtomicReference<MainPanel> panel = new AtomicReference<>();
    try {
      SwingUtilities.invokeAndWait(
          () -> {
            try (var responses = mockStatic(HttpResponse.class);
                var bytesFactory = mockStatic(ByteArray.class)) {
              ByteArray bytes = mock(ByteArray.class);
              bytesFactory.when(() -> ByteArray.byteArray(any(byte[].class))).thenReturn(bytes);
              responses
                  .when(() -> HttpResponse.httpResponse(any(ByteArray.class)))
                  .thenReturn(mock(HttpResponse.class));
              MainPanel p = new MainPanel(work);
              panel.set(p);
              Rule seed = CoreTest.rule();
              p.newDraft(
                  new Rule(
                      seed.id(),
                      seed.enabled(),
                      seed.name(),
                      seed.protocol(),
                      seed.host(),
                      seed.port(),
                      seed.method(),
                      seed.path(),
                      seed.matchQuery(),
                      seed.mode(),
                      Rule.OverrideType.INLINE_BODY,
                      "x".repeat(2 * 1024 * 1024),
                      "",
                      "text/plain",
                      seed.noCache()));
              find(p, JButton.class, "Save").doClick();
              assertTrue(work.engine.configuration().rules().isEmpty());
              assertEquals(
                  "Editor is still loading", ((JLabel) CodeEditorTest.named(p, "rule.status")).getText());
            }
          });
    } finally {
      if (panel.get() != null) SwingUtilities.invokeAndWait(panel.get()::close);
      work.close();
    }
  }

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
    try {
      SwingUtilities.invokeAndWait(
          () -> {
            try (var onEdt = mockStatic(HttpResponse.class);
                var bytesFactory = mockStatic(ByteArray.class)) {
              ByteArray bytes = mock(ByteArray.class);
              bytesFactory.when(() -> ByteArray.byteArray(any(byte[].class))).thenReturn(bytes);
              onEdt
                  .when(() -> HttpResponse.httpResponse(any(ByteArray.class)))
                  .thenReturn(mock(HttpResponse.class));
              if (Boolean.getBoolean("ctw.uiPreview"))
                try {
                  UIManager.setLookAndFeel("javax.swing.plaf.nimbus.NimbusLookAndFeel");
                } catch (Exception e) {
                  throw new RuntimeException(e);
                }
              MainPanel p = new MainPanel(work);
              panel.set(p);
              Rule seed = CoreTest.rule();
              seed =
                  new Rule(
                      seed.id(),
                      true,
                      "Frontend application",
                      seed.protocol(),
                      seed.host(),
                      seed.port(),
                      seed.method(),
                      seed.path(),
                      true,
                      seed.mode(),
                      seed.type(),
                      sampleSource(),
                      "",
                      "application/javascript",
                      true);
              p.newDraft(seed);
            }
          });
      onEdt(() -> find(panel.get(), JButton.class, "Save").doClick());
      await(
          () ->
              work.engine.configuration().rules().size() == 1
                  && onEdtValue(() -> find(panel.get(), JButton.class, "Save").isEnabled()));
      onEdt(
          () -> {
            @SuppressWarnings("unchecked")
            JComboBox<Rule.ExecutionMode> execution =
                (JComboBox<Rule.ExecutionMode>)
                    CodeEditorTest.named(panel.get(), "rule.execution");
            execution.setSelectedItem(Rule.ExecutionMode.IMMEDIATE);
            ((JSpinner) CodeEditorTest.named(panel.get(), "rule.responseStatus")).setValue(201);
            ((JTextArea) CodeEditorTest.named(panel.get(), "rule.responseHeaders"))
                .setText("X-Override: local");
            find(panel.get(), JButton.class, "Save").doClick();
          });
      await(
          () -> {
            Rule saved = work.engine.configuration().rules().getFirst();
            return saved.executionMode() == Rule.ExecutionMode.IMMEDIATE
                && saved.responseStatus() == 201
                && onEdtValue(() -> find(panel.get(), JButton.class, "Save").isEnabled());
          });
      onEdt(
          () -> {
            Rule saved = work.engine.configuration().rules().getFirst();
            assertEquals("X-Override: local", saved.responseHeaders());
            @SuppressWarnings("unchecked")
            JComboBox<Rule.ExecutionMode> execution =
                (JComboBox<Rule.ExecutionMode>)
                    CodeEditorTest.named(panel.get(), "rule.execution");
            execution.setSelectedItem(Rule.ExecutionMode.UPSTREAM_RESPONSE);
            try (var responses = mockStatic(HttpResponse.class);
                var bytesFactory = mockStatic(ByteArray.class)) {
              ByteArray bytes = mock(ByteArray.class);
              bytesFactory.when(() -> ByteArray.byteArray(any(byte[].class))).thenReturn(bytes);
              responses
                  .when(() -> HttpResponse.httpResponse(any(ByteArray.class)))
                  .thenReturn(mock(HttpResponse.class));
              find(panel.get(), JButton.class, "Discard").doClick();
            }
            assertEquals(Rule.ExecutionMode.IMMEDIATE, execution.getSelectedItem());
          });
      onEdt(() -> find(panel.get(), JCheckBox.class, "Enable overrides").doClick());
      await(
          () ->
              !work.engine.configuration().enabled()
                  && onEdtValue(
                      () -> find(panel.get(), JCheckBox.class, "Enable overrides").isEnabled()));
      onEdt(() -> find(panel.get(), JCheckBox.class, "Enable overrides").doClick());
      await(
          () ->
              work.engine.configuration().enabled()
                  && onEdtValue(
                      () -> find(panel.get(), JCheckBox.class, "Enable overrides").isEnabled()));
      onEdt(
          () -> {
            MainPanel p = panel.get();
            JTable rules = (JTable) descendant(p, JTable.class);
            rules.setRowHeight(20);
            assertRuleLinesFit(rules);
            p.setSize(1440, 900);
            layout(p);
            layout(p);
            CodeEditor code = (CodeEditor) descendant(p, CodeEditor.class);
            assertTrue(
                code.getHeight() > 580,
                "Response editor should occupy most of the panel height: " + code.getHeight());
            int normalWidth = code.getWidth();
            find(p, JToggleButton.class, "Focus editor").doClick();
            layout(p);
            layout(p);
            assertTrue(
                code.getWidth() > normalWidth + 200,
                "Focus mode should reclaim the rules sidebar");
            find(p, JToggleButton.class, "Focus editor").doClick();
            layout(p);
            layout(p);
            if (Boolean.getBoolean("ctw.uiPreview")) render(p, "target/ui-preview.png");
            find(p, JToggleButton.class, "Focus editor").doClick();
            layout(p);
            layout(p);
            if (Boolean.getBoolean("ctw.uiPreview")) render(p, "target/ui-preview-focus.png");
          });
    } finally {
      if (panel.get() != null) onEdt(panel.get()::close);
      work.close();
    }
  }

  static void assertRuleLinesFit(JTable rules) {
    Component cell = rules.prepareRenderer(rules.getCellRenderer(0, 1), 0, 1);
    cell.setBounds(0, 0, 240, rules.getRowHeight(0) - rules.getRowMargin());
    Container content = (Container) cell;
    content.doLayout();
    for (Component child : content.getComponents()) {
      JLabel label = (JLabel) child;
      assertTrue(
          label.getHeight() >= label.getFontMetrics(label.getFont()).getHeight(),
          "Theme must leave enough height for each rule line: " + label.getText());
    }
  }

  private static void layout(Container c) {
    c.doLayout();
    for (Component child : c.getComponents()) if (child instanceof Container p) layout(p);
  }

  private static Component descendant(Container c, Class<?> type) {
    for (Component child : c.getComponents()) {
      if (type.isInstance(child)) return child;
      if (child instanceof Container p) {
        Component found = descendant(p, type);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static void render(JPanel p, String path) {
    java.awt.image.BufferedImage image =
        new java.awt.image.BufferedImage(
            p.getWidth(), p.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
    JWindow window = new JWindow();
    window.setContentPane(p);
    window.setSize(p.getSize());
    window.setVisible(true);
    Graphics2D g = image.createGraphics();
    try {
      p.printAll(g);
    } finally {
      g.dispose();
      window.dispose();
    }
    try {
      javax.imageio.ImageIO.write(image, "png", java.nio.file.Path.of(path).toFile());
    } catch (java.io.IOException e) {
      throw new RuntimeException(e);
    }
  }

  private static String sampleSource() {
    return """
    // Local source override · changes apply after Save
    const settings = {
      apiBase: 'https://example.test/api',
      featureFlags: { preview: true, diagnostics: false },
      retryDelay: 1000,
    };

    /** Fetch and render the latest application data. */
    async function loadDashboard(userId) {
      const response = await fetch(`${settings.apiBase}/users/${userId}`, {
        method: 'GET',
        headers: { 'Accept': 'application/json' },
      });

      if (!response.ok) {
        throw new Error(`Request failed: ${response.status}`);
      }

      const { profile, activity } = await response.json();
      renderProfile(profile);
      renderActivity(activity.filter(item => item.visible));
    }

    function renderProfile(profile) {
      const name = document.querySelector('[data-user-name]');
      name.textContent = profile.displayName ?? 'Guest';
    }

    function renderActivity(items) {
      const list = document.querySelector('[data-activity]');
      list.replaceChildren(...items.map(item => {
        const row = document.createElement('li');
        row.textContent = item.description;
        return row;
      }));
    }

    loadDashboard('preview-user').catch(console.error);
    """;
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

  private static void onEdt(Runnable action) throws Exception {
    SwingUtilities.invokeAndWait(action);
  }

  private static void await(java.util.function.BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(10);
    assertTrue(condition.getAsBoolean(), "condition did not become true");
  }

  private static boolean onEdtValue(java.util.function.BooleanSupplier condition) {
    AtomicReference<Boolean> result = new AtomicReference<>();
    try {
      onEdt(() -> result.set(condition.getAsBoolean()));
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
    return result.get();
  }
}
