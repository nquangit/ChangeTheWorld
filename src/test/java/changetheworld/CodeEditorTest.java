package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.*;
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
    onEdt(
        e -> {
          e.setSource("alpha beta alpha", "text/plain", "/test.txt");
          field(e, "editor.find").setText("alpha");
          e.findNext(true);
          assertEquals("alpha", e.textArea().getSelectedText());
          assertTrue(e.textArea().getHighlighter().getHighlights().length >= 2);
          field(e, "editor.replace").setText("$literal");
          e.replaceAll();
          assertEquals("$literal beta $literal", e.textArea().getText());
          e.textArea().undoLastAction();
          assertEquals("alpha beta alpha", e.textArea().getText());
          field(e, "editor.find").setText("[");
          ((JCheckBox) named(e, "editor.regex")).setSelected(true);
          e.replaceAll();
          assertEquals("alpha beta alpha", e.textArea().getText());
        });
  }

  @Test
  void regexReplacementGroupsAndSingleReplace() throws Exception {
    onEdt(
        e -> {
          e.setSource("item1 item2", "text/plain", "");
          field(e, "editor.find").setText("item(\\d)");
          field(e, "editor.replace").setText("value$1");
          ((JCheckBox) named(e, "editor.regex")).setSelected(true);
          e.replaceAll();
          assertEquals("value1 value2", e.textArea().getText());
          e.textArea().undoLastAction();
          field(e, "editor.find").setText("item1");
          field(e, "editor.replace").setText("first");
          e.textArea().setCaretPosition(0);
          e.replaceOne();
          assertEquals("first item2", e.textArea().getText());
        });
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
