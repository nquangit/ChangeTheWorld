package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import java.awt.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import javax.swing.*;
import javax.swing.text.Document;
import org.junit.jupiter.api.Test;

class Schema3UiTest {
  @Test
  void loadingAndSavingSchema3RuleRoundTripsEveryMatchField() throws Exception {
    Rule expected = schema3Rule();
    Fixture fixture = new Fixture(url -> true);
    fixture.work.engine.update(new Configuration(3, true, false, List.of(expected)));
    try {
      fixture.createPanel(results -> {});
      onEdt(
          () ->
              fixture.withNative(
                  () -> {
                    JTable rules = (JTable) named(fixture.panel, "rules.table");
                    rules.setRowSelectionInterval(0, 0);
                    assertEquals("any", combo(fixture.panel, "rule.protocol").getSelectedItem());
                    assertEquals(Rule.HostMode.WILDCARD, combo(fixture.panel, "rule.hostMode").getSelectedItem());
                    assertEquals("80,443,8000-8100", text(fixture.panel, "rule.ports").getText());
                    assertEquals("GET,POST", text(fixture.panel, "rule.methods").getText());
                    assertEquals(Rule.PathMode.GLOB, combo(fixture.panel, "rule.pathMode").getSelectedItem());
                    assertTrue(check(fixture.panel, "rule.inScopeOnly").isSelected());
                    assertEquals(2, ((JTable) named(fixture.panel, "rule.conditions")).getRowCount());
                    ((JButton) named(fixture.panel, "rule.save")).doClick();
                  }));

      await(() -> onEdtValue(() -> named(fixture.panel, "rule.save").isEnabled()));
      assertEquals(expected, fixture.work.engine.configuration().rules().getFirst());
    } finally {
      fixture.close();
    }
  }

  @Test
  void successfulSaveReloadsNormalizedMetadataWithoutReplacingEditorDocument() throws Exception {
    Fixture fixture = new Fixture(url -> true);
    try {
      fixture.createPanel(results -> {});
      AtomicReference<Document> document = new AtomicReference<>();
      onEdt(
          () ->
              fixture.withNative(
                  () -> {
                    fixture.panel.newDraft(schema3Rule().withId(UUID.randomUUID(), "  Spaced name  "));
                    document.set(descendant(fixture.panel, CodeEditor.class).textArea().getDocument());
                    text(fixture.panel, "rule.name").setText("  Spaced name  ");
                    text(fixture.panel, "rule.methods").setText(" get , post ");
                    text(fixture.panel, "rule.ports").setText(" 80 , 443 ");
                    text(fixture.panel, "rule.path").setText("/assets?q=1");
                    combo(fixture.panel, "rule.pathMode").setSelectedItem(Rule.PathMode.EXACT);
                    check(fixture.panel, "rule.matchQuery").setSelected(false);
                    JTable conditions = (JTable) named(fixture.panel, "rule.conditions");
                    conditions.setValueAt("  X-Trace  ", 0, ConditionTable.NAME_COLUMN);
                    ((JButton) named(fixture.panel, "rule.save")).doClick();
                  }));

      await(() -> onEdtValue(() -> named(fixture.panel, "rule.save").isEnabled()));
      Rule saved = fixture.work.engine.configuration().rules().getFirst();
      assertEquals("Spaced name", saved.name());
      assertEquals("GET,POST", saved.methods());
      assertEquals("80,443", saved.ports());
      assertEquals("/assets", saved.path());
      onEdt(
          () -> {
            assertEquals("Spaced name", text(fixture.panel, "rule.name").getText());
            assertEquals("GET,POST", text(fixture.panel, "rule.methods").getText());
            assertEquals("80,443", text(fixture.panel, "rule.ports").getText());
            assertEquals(
                "X-Trace",
                ((JTable) named(fixture.panel, "rule.conditions")).getValueAt(
                    0, ConditionTable.NAME_COLUMN));
            assertSame(
                document.get(), descendant(fixture.panel, CodeEditor.class).textArea().getDocument());
          });
    } finally {
      fixture.close();
    }
  }

  @Test
  void invalidConditionRegexShowsInlineErrorAndIsNotSaved() throws Exception {
    Fixture fixture = new Fixture(url -> true);
    try {
      fixture.createPanel(results -> {});
      onEdt(
          () ->
              fixture.withNative(
                  () -> {
                    fixture.panel.newDraft(schema3Rule().withId(UUID.randomUUID(), "bad regex"));
                    JTable conditions = (JTable) named(fixture.panel, "rule.conditions");
                    conditions.setValueAt(MatchCondition.Operator.REGEX, 0, ConditionTable.OPERATOR_COLUMN);
                    conditions.setValueAt("(", 0, ConditionTable.VALUE_COLUMN);
                    ((JButton) named(fixture.panel, "rule.save")).doClick();
                  }));
      await(() -> onEdtValue(() -> named(fixture.panel, "rule.error").isVisible()));
      assertTrue(fixture.work.engine.configuration().rules().isEmpty());
      onEdt(
          () ->
              assertTrue(
                  ((JLabel) named(fixture.panel, "rule.error")).getText().contains("Rule not saved")));
    } finally {
      fixture.close();
    }
  }

  @Test
  void urlTestRunsExplainOnWorkspaceWorkerAndReturnsWinnerOnEdt() throws Exception {
    AtomicReference<String> matchingThread = new AtomicReference<>();
    Fixture fixture = new Fixture(url -> {
      matchingThread.set(Thread.currentThread().getName());
      return true;
    });
    // URL tests carry no headers/body, so use a rule without request-data conditions.
    Rule rule = schema3Rule(List.of()).withInScopeOnly(true);
    fixture.work.engine.update(new Configuration(3, true, false, List.of(rule)));
    CountDownLatch shown = new CountDownLatch(1);
    AtomicReference<List<RuleEngine.Explanation>> result = new AtomicReference<>();
    AtomicBoolean presenterOnEdt = new AtomicBoolean();
    try {
      fixture.createPanel(
          explanations -> {
            result.set(explanations);
            presenterOnEdt.set(SwingUtilities.isEventDispatchThread());
            shown.countDown();
          });
      onEdt(
          () -> {
            text(fixture.panel, "rule.testMethod").setText("POST");
            text(fixture.panel, "rule.testUrl").setText("https://api.example.com/assets/x.js");
            ((JButton) named(fixture.panel, "rule.testButton")).doClick();
          });

      assertTrue(shown.await(5, java.util.concurrent.TimeUnit.SECONDS));
      assertNotNull(matchingThread.get());
      assertFalse(matchingThread.get().startsWith("AWT-EventQueue"));
      assertTrue(presenterOnEdt.get());
      assertTrue(result.get().getFirst().winner());
    } finally {
      fixture.close();
    }
  }

  @Test
  void unloadDisposesOpenRuleTestDialogs() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeFalse(
        GraphicsEnvironment.isHeadless(), "needs a display (run under xvfb-run)");
    Fixture fixture = new Fixture(url -> true);
    fixture.work.engine.update(new Configuration(3, true, false, List.of(schema3Rule(List.of()))));
    try {
      fixture.createPanel(null); // default presenter opens a real modeless dialog
      onEdt(
          () -> {
            text(fixture.panel, "rule.testUrl").setText("https://api.example.com/assets/x.js");
            ((JButton) named(fixture.panel, "rule.testButton")).doClick();
          });
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
      AtomicReference<Integer> open = new AtomicReference<>(0);
      while (open.get() == 0 && System.nanoTime() < deadline) {
        onEdt(() -> open.set(fixture.panel.openTestDialogs()));
        Thread.sleep(20);
      }
      assertEquals(1, open.get());
      onEdt(fixture.panel::close);
      onEdt(
          () -> {
            assertEquals(0, fixture.panel.openTestDialogs());
            for (Window w : Window.getWindows())
              assertFalse(w instanceof JDialog && w.isDisplayable(), "dialog left open");
          });
    } finally {
      fixture.close();
    }
  }

  private static Rule schema3Rule() {
    return schema3Rule(
        List.of(
            new MatchCondition(MatchCondition.Field.HEADER, "X-Test", MatchCondition.Operator.EQUALS, "yes", false),
            new MatchCondition(MatchCondition.Field.BODY, "", MatchCondition.Operator.REGEX, "token", true)));
  }

  private static Rule schema3Rule(List<MatchCondition> conditions) {
    return new Rule(
        UUID.randomUUID(), true, "schema 3", "any", "*.example.com", Rule.HostMode.WILDCARD,
        "80,443,8000-8100", "GET,POST", "/assets/*.js", Rule.PathMode.GLOB, true,
        conditions,
        true, Rule.OverrideType.INLINE_BODY, "body", "", "text/plain", true,
        Rule.ExecutionMode.UPSTREAM_RESPONSE, 200, "");
  }

  private static final class Fixture implements AutoCloseable {
    final MontoyaApi api = mock(MontoyaApi.class, RETURNS_DEEP_STUBS);
    final Workspace work;
    MainPanel panel;

    Fixture(Predicate<String> inScope) {
      HttpResponseEditor raw = mock(HttpResponseEditor.class);
      when(raw.uiComponent()).thenReturn(new JPanel());
      when(api.userInterface().createHttpResponseEditor()).thenReturn(raw);
      when(api.userInterface().currentEditorFont()).thenReturn(new Font(Font.MONOSPACED, Font.PLAIN, 12));
      work = new Workspace(api, inScope);
    }

    void createPanel(java.util.function.Consumer<List<RuleEngine.Explanation>> presenter)
        throws Exception {
      onEdt(() -> withNative(() -> panel = new MainPanel(work, presenter)));
    }

    void withNative(Runnable action) {
      try (var responses = mockStatic(HttpResponse.class);
          var bytesFactory = mockStatic(ByteArray.class)) {
        ByteArray bytes = mock(ByteArray.class);
        bytesFactory.when(() -> ByteArray.byteArray(any(byte[].class))).thenReturn(bytes);
        responses.when(() -> HttpResponse.httpResponse(any(ByteArray.class))).thenReturn(mock(HttpResponse.class));
        action.run();
      }
    }

    public void close() throws Exception {
      if (panel != null) onEdt(panel::close);
      work.close();
    }
  }

  private static JTextField text(Container root, String name) {
    return (JTextField) named(root, name);
  }

  private static JComboBox<?> combo(Container root, String name) {
    return (JComboBox<?>) named(root, name);
  }

  private static JCheckBox check(Container root, String name) {
    return (JCheckBox) named(root, name);
  }

  private static Component named(Container root, String name) {
    return CodeEditorTest.named(root, name);
  }

  private static <T> T descendant(Container root, Class<T> type) {
    for (Component child : root.getComponents()) {
      if (type.isInstance(child)) return type.cast(child);
      if (child instanceof Container container) {
        T found = descendant(container, type);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static void onEdt(Runnable action) throws Exception {
    SwingUtilities.invokeAndWait(action);
  }

  private static boolean onEdtValue(BooleanSupplier condition) {
    AtomicBoolean value = new AtomicBoolean();
    try {
      onEdt(() -> value.set(condition.getAsBoolean()));
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
    return value.get();
  }

  private static void await(BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(10);
    assertTrue(condition.getAsBoolean(), "condition did not become true");
  }
}
