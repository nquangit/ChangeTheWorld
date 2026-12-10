package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.*;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.junit.jupiter.api.Test;

class CodeEditorTest {
  private void onEdt(java.util.function.Consumer<CodeEditor> test) throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          try (CodeEditor e = new CodeEditor(new Font(Font.MONOSPACED, Font.PLAIN, 13))) {
            test.accept(e);
          }
        });
  }

  @Test
  void syntaxGutterAndCurrentLine() throws Exception {
    onEdt(
        e -> {
          e.setSource(
              "const greeting = 'héllo';\nconsole.log(greeting);",
              "application/javascript",
              "/app.js");
          assertEquals(
              SyntaxConstants.SYNTAX_STYLE_JAVASCRIPT, e.textArea().getSyntaxEditingStyle());
          assertTrue(e.scrollPane().getLineNumbersEnabled());
          assertTrue(e.textArea().getHighlightCurrentLine());
          assertTrue(e.textArea().isCodeFoldingEnabled());
          assertTrue(e.textArea().getFont().getSize() >= 14);
          assertNotEquals(
              e.textArea().getBackground(), e.textArea().getCurrentLineHighlightColor());
        });
  }

  @Test
  void literalFindReplaceUndoAndInvalidRegex() throws Exception {
    CodeEditor e = createEditor();
    try {
      onEdt(
          () -> {
          e.setSource("alpha beta alpha", "text/plain", "/test.txt");
          field(e, "editor.find").setText("alpha");
          e.findNext(true);
          assertEquals("alpha", e.textArea().getSelectedText());
          assertTrue(e.textArea().getHighlighter().getHighlights().length >= 2);
          field(e, "editor.replace").setText("$literal");
          e.replaceAll();
          });
      await(() -> onEdtValue(() -> e.textArea().getText().equals("$literal beta $literal")));
      onEdt(
          () -> {
          assertEquals("$literal beta $literal", e.textArea().getText());
          e.textArea().undoLastAction();
          assertEquals("alpha beta alpha", e.textArea().getText());
          field(e, "editor.find").setText("[");
          ((JCheckBox) named(e, "editor.regex")).setSelected(true);
          e.replaceAll();
          assertEquals("alpha beta alpha", e.textArea().getText());
          });
    } finally {
      onEdt(e::close);
    }
  }

  @Test
  void regexReplacementGroupsAndSingleReplace() throws Exception {
    CodeEditor e = createEditor();
    try {
      onEdt(
          () -> {
          e.setSource("item1 item2", "text/plain", "");
          field(e, "editor.find").setText("item(\\d)");
          field(e, "editor.replace").setText("value$1");
          ((JCheckBox) named(e, "editor.regex")).setSelected(true);
          e.replaceAll();
          });
      await(() -> onEdtValue(() -> e.textArea().getText().equals("value1 value2")));
      onEdt(
          () -> {
          assertEquals("value1 value2", e.textArea().getText());
          e.textArea().undoLastAction();
          field(e, "editor.find").setText("item1");
          field(e, "editor.replace").setText("first");
          e.textArea().setCaretPosition(0);
          e.replaceOne();
          assertEquals("first item2", e.textArea().getText());
          });
    } finally {
      onEdt(e::close);
    }
  }

  @Test
  void closeStopsEditorResources() throws Exception {
    onEdt(
        e -> {
          e.setSource("function f() { return 1; }", "application/javascript", "/app.js");
          e.close();
          assertEquals(0, e.textArea().getParserCount());
          assertFalse(e.textArea().isCodeFoldingEnabled());
          assertFalse(e.textArea().getMarkOccurrences());
          assertEquals(0, e.textArea().getCaret().getBlinkRate());
        });
  }

  @Test
  void languagesAndLargeSearchHaveBoundedHighlights() throws Exception {
    assertEquals(
        SyntaxConstants.SYNTAX_STYLE_JSON,
        CodeEditor.styleFor("application/problem+json", "/data"));
    assertEquals(SyntaxConstants.SYNTAX_STYLE_HTML, CodeEditor.styleFor("", "/index.html?v=2"));
    assertEquals(SyntaxConstants.SYNTAX_STYLE_CSS, CodeEditor.styleFor("text/css", "/style"));
    onEdt(
        e -> {
          e.setSource("word ".repeat(2000), "text/plain", "");
          field(e, "editor.find").setText("word");
          e.findNext(true);
          assertTrue(e.textArea().getHighlighter().getHighlights().length <= 501);
          e.hideSearch();
          assertTrue(e.textArea().getHighlighter().getHighlights().length <= 1);
        });
  }

  @Test
  void largeModeDisablesExpensiveFeaturesForLargeContentAndLongLines() throws Exception {
    CodeEditor e = createEditor();
    try {
      onEdt(() -> e.setSource("x".repeat(1024 * 1024 + 1), "application/javascript", "/a.js"));
      await(() -> !e.isLoading());
      onEdt(
          () -> {
            assertTrue(e.isLargeMode());
            assertEquals(SyntaxConstants.SYNTAX_STYLE_NONE, e.textArea().getSyntaxEditingStyle());
            assertFalse(e.textArea().isCodeFoldingEnabled());
            assertFalse(e.textArea().isBracketMatchingEnabled());
            assertFalse(e.textArea().getHighlightCurrentLine());
            assertFalse(e.textArea().getMarkOccurrences());
            assertFalse(((JCheckBox) named(e, "editor.wrap")).isEnabled());
            assertTrue(named(e, "editor.largeBanner").isVisible());
            ((JButton) named(e, "editor.enableHighlighting")).doClick();
            assertEquals(
                SyntaxConstants.SYNTAX_STYLE_JAVASCRIPT,
                e.textArea().getSyntaxEditingStyle());
            assertTrue(e.textArea().isCodeFoldingEnabled());
            assertFalse(((JCheckBox) named(e, "editor.wrap")).isEnabled());
          });

      onEdt(() -> e.setSource("x".repeat(10_001), "application/javascript", "/a.js"));
      await(() -> onEdtValue(e::isLargeMode));
      onEdt(() -> assertFalse(e.textArea().isCodeFoldingEnabled()));

      onEdt(
          () -> {
            e.setSource("x", "application/javascript", "/a.js");
            e.textArea().append("x".repeat(1024 * 1024));
            assertTrue(e.isLargeMode());
            assertFalse(e.textArea().isCodeFoldingEnabled());
          });
    } finally {
      onEdt(e::close);
    }
  }

  @Test
  void backgroundLoadUsesLatestGenerationReattachesListenersAndHasNoLoadUndo() throws Exception {
    CodeEditor e = createEditor();
    AtomicInteger changes = new AtomicInteger();
    try {
      onEdt(
          () -> {
            e.addContentListener(changes::incrementAndGet);
            e.setSource("A".repeat(2 * 1024 * 1024), "text/plain", "");
            e.setSource("latest", "text/plain", "");
            field(e, "editor.find").setText("not present");
            field(e, "editor.replace").setText("unused");
            e.replaceAll();
          });
      await(() -> !e.isLoading());
      await(
          () ->
              onEdtValue(
                  () ->
                      ((JLabel) named(e, "editor.status"))
                          .getText()
                          .startsWith("0 replacements")));
      onEdt(
          () -> {
            assertEquals("latest", e.textArea().getText());
            assertEquals(0, changes.get(), "loading content must not look like a user edit");
            e.textArea().undoLastAction();
            assertEquals("latest", e.textArea().getText());
          });

      onEdt(() -> e.setSource("B".repeat(300 * 1024), "text/plain", ""));
      await(() -> !e.isLoading());
      onEdt(
          () -> {
            assertEquals(0, changes.get());
            e.textArea().append("!");
            assertEquals(1, changes.get(), "listener must follow the replacement document");
            e.textArea().undoLastAction();
            assertEquals("B".repeat(300 * 1024), e.textArea().getText());
          });
    } finally {
      onEdt(e::close);
    }
  }

  @Test
  void formatJsonIsStrictPrettyAndUndoable() throws Exception {
    CodeEditor e = createEditor();
    try {
      onEdt(
          () -> {
            e.setSource("{\"n\":1e+09,\"html\":\"<b>\"}", "application/json", "");
            e.formatJson();
            assertEquals("{\n  \"n\": 1e+09,\n  \"html\": \"<b>\"\n}", e.textArea().getText());
            e.textArea().undoLastAction();
            assertEquals("{\"n\":1e+09,\"html\":\"<b>\"}", e.textArea().getText());
            e.setSource("{'not':'strict'}", "application/json", "");
            e.formatJson();
            assertEquals("{'not':'strict'}", e.textArea().getText());
            assertTrue(((JLabel) named(e, "editor.status")).getText().startsWith("Invalid JSON"));
          });
    } finally {
      onEdt(e::close);
    }
  }

  @Test
  void backgroundFormatRejectsTextChangedWhileParsing() throws Exception {
    CodeEditor e = createEditor();
    try {
      String json = "{\"value\":\"" + "x".repeat(300 * 1024) + "\"}";
      onEdt(() -> e.setSource(json, "application/json", ""));
      await(() -> !e.isLoading());
      onEdt(
          () -> {
            e.formatJson();
            e.textArea().append("changed");
          });
      await(
          () ->
              onEdtValue(
                  () ->
                      ((JLabel) named(e, "editor.status"))
                          .getText()
                          .equals("Text changed; run again")));
      onEdt(() -> assertTrue(e.textArea().getText().endsWith("changed")));
    } finally {
      onEdt(e::close);
    }
  }

  @Test
  void replaceAllRunsInBackgroundAndRejectsStaleResult() throws Exception {
    CodeEditor e = createEditor();
    try {
      onEdt(
          () -> {
            e.setSource("alpha beta alpha", "text/plain", "");
            field(e, "editor.find").setText("alpha");
            field(e, "editor.replace").setText("value");
            e.replaceAll();
          });
      await(() -> onEdtValue(() -> e.textArea().getText().equals("value beta value")));

      onEdt(
          () -> {
            e.setSource("a".repeat(300 * 1024), "text/plain", "");
            field(e, "editor.find").setText("a");
            field(e, "editor.replace").setText("b");
          });
      await(() -> !e.isLoading());
      onEdt(
          () -> {
            e.replaceAll();
            e.textArea().append("changed");
          });
      await(
          () ->
              onEdtValue(
                  () ->
                      ((JLabel) named(e, "editor.status"))
                          .getText()
                          .equals("Text changed; run again")));
      onEdt(() -> assertTrue(e.textArea().getText().endsWith("changed")));
    } finally {
      onEdt(e::close);
    }
  }

  private static CodeEditor createEditor() throws Exception {
    AtomicReference<CodeEditor> editor = new AtomicReference<>();
    onEdt(
        () ->
            editor.set(new CodeEditor(new Font(Font.MONOSPACED, Font.PLAIN, 13))));
    return editor.get();
  }

  private static void onEdt(Runnable action) throws Exception {
    SwingUtilities.invokeAndWait(action);
  }

  private static boolean onEdtValue(BooleanSupplier value) {
    AtomicReference<Boolean> result = new AtomicReference<>();
    try {
      onEdt(() -> result.set(value.getAsBoolean()));
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
    return result.get();
  }

  private static void await(BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }
    assertTrue(condition.getAsBoolean(), "condition did not become true");
  }

  static JTextField field(Container e, String name) {
    return (JTextField) named(e, name);
  }

  static Component named(Container parent, String name) {
    for (Component c : parent.getComponents()) {
      if (name.equals(c.getName())) return c;
      if (c instanceof Container p) {
        Component found = named(p, name);
        if (found != null) return found;
      }
    }
    return null;
  }
}
