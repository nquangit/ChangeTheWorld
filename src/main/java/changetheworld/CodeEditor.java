package changetheworld;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import java.util.regex.*;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.text.*;
import org.fife.ui.rsyntaxtextarea.*;
import org.fife.ui.rtextarea.*;

/** Swing source editor. Search is explicit and match decorations are bounded. */
public final class CodeEditor extends JPanel implements AutoCloseable {
  private final RSyntaxTextArea area = new RSyntaxTextArea();
  private final RTextScrollPane scroll = new RTextScrollPane(area, true);
  private final JComboBox<String> language =
      new JComboBox<>(
          new String[] {"Auto", "JavaScript", "JSON", "HTML", "CSS", "XML", "Plain text"});
  private final JComboBox<String> palette =
      new JComboBox<>(new String[] {"Auto theme", "Light", "Dark"});
  private final JTextField find = new JTextField(14), replacement = new JTextField(14);
  private final JCheckBox matchCase = new JCheckBox("Case"),
      regex = new JCheckBox("Regex"),
      wholeWord = new JCheckBox("Word");
  private final JPanel search = new JPanel(new GridBagLayout());
  private final JLabel replaceLabel = new JLabel("Replace");
  private final JPanel replaceRow = new JPanel(new BorderLayout(6, 0));
  private final JLabel result = new JLabel("Ctrl+F to find · Ctrl+H to replace"),
      position = new JLabel("Ln 1, Col 1");
  private final List<Object> highlights = new ArrayList<>();
  private String automaticStyle = SyntaxConstants.SYNTAX_STYLE_NONE;
  private Color matchColor = new Color(255, 230, 155);

  public CodeEditor(Font font) {
    super(new BorderLayout());
    setMinimumSize(new Dimension(0, 120));
    setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
    area.setFont(
        (font == null ? new Font(Font.MONOSPACED, Font.PLAIN, 14) : font)
            .deriveFont((float) Math.max(14, font == null ? 14 : font.getSize())));
    area.setTabSize(2);
    area.setTabsEmulated(true);
    area.setCodeFoldingEnabled(true);
    area.setAntiAliasingEnabled(true);
    area.setHighlightCurrentLine(true);
    area.setBracketMatchingEnabled(true);
    area.setPaintMatchedBracketPair(true);
    area.setMarkOccurrences(true);
    area.setMarkOccurrencesDelay(400);
    area.setMargin(new Insets(7, 8, 7, 8));
    scroll.setBorder(BorderFactory.createEmptyBorder());
    scroll.setFoldIndicatorEnabled(true);
    var toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
    toolbar.add(new JLabel("Language"));
    toolbar.add(language);
    toolbar.add(palette);
    JCheckBox wrap = new JCheckBox("Wrap");
    wrap.addActionListener(e -> area.setLineWrap(wrap.isSelected()));
    toolbar.add(wrap);
    button(toolbar, "Find / Replace", () -> showSearch(true));
    button(toolbar, "A−", () -> zoom(-1));
    button(toolbar, "A+", () -> zoom(1));
    language.addActionListener(e -> updateLanguage());
    palette.addActionListener(e -> applyTheme());
    var top = new JPanel(new BorderLayout());
    top.add(toolbar, BorderLayout.NORTH);
    buildSearch();
    search.setVisible(false);
    top.add(search, BorderLayout.CENTER);
    add(top, BorderLayout.NORTH);
    add(scroll, BorderLayout.CENTER);
    JPanel footer = new JPanel(new BorderLayout(8, 0));
    footer.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
    footer.add(result, BorderLayout.CENTER);
    footer.add(position, BorderLayout.EAST);
    add(footer, BorderLayout.SOUTH);
    area.addCaretListener(e -> updatePosition());
    area.getDocument()
        .addDocumentListener(
            new DocumentListener() {
              public void insertUpdate(DocumentEvent e) {
                changed();
              }

              public void removeUpdate(DocumentEvent e) {
                changed();
              }

              public void changedUpdate(DocumentEvent e) {}

              private void changed() {
                clearHighlights();
                area.setMarkOccurrences(area.getDocument().getLength() <= 1024 * 1024);
                updatePosition();
              }
            });
    bind("control F", () -> showSearch(false));
    bind("meta F", () -> showSearch(false));
    bind("control H", () -> showSearch(true));
    bind("meta H", () -> showSearch(true));
    bind("F3", () -> findNext(true));
    bind("shift F3", () -> findNext(false));
    bind("ESCAPE", this::hideSearch);
    bind("control EQUALS", () -> zoom(1));
    bind("control MINUS", () -> zoom(-1));
    find.addActionListener(e -> findNext(true));
    replacement.addActionListener(e -> replaceOne());
    applyTheme();
  }

  private void buildSearch() {
    search.setBorder(BorderFactory.createEmptyBorder(2, 8, 7, 8));
    JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
    options.add(matchCase);
    options.add(regex);
    options.add(wholeWord);
    button(options, "Previous", () -> findNext(false));
    button(options, "Next", () -> findNext(true));
    button(options, "×", this::hideSearch);
    GridBagConstraints c = new GridBagConstraints();
    c.insets = new Insets(2, 0, 2, 6);
    c.gridx = 0;
    c.gridy = 0;
    c.anchor = GridBagConstraints.WEST;
    search.add(new JLabel("Find"), c);
    c.gridx = 1;
    c.weightx = 1;
    c.fill = GridBagConstraints.HORIZONTAL;
    search.add(find, c);
    c.gridx = 2;
    c.weightx = 0;
    search.add(options, c);
    JPanel replaceButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    button(replaceButtons, "Replace", this::replaceOne);
    button(replaceButtons, "Replace all", this::replaceAll);
    replaceRow.add(replacement, BorderLayout.CENTER);
    replaceRow.add(replaceButtons, BorderLayout.EAST);
    c.gridy = 1;
    c.gridx = 0;
    search.add(replaceLabel, c);
    c.gridx = 1;
    c.gridwidth = 2;
    c.weightx = 1;
    search.add(replaceRow, c);
    find.setToolTipText("Enter / F3: next · Shift+F3: previous · Esc: close");
    replacement.setToolTipText("Regex replacement supports $1, $2…");
    find.setName("editor.find");
    replacement.setName("editor.replace");
    regex.setName("editor.regex");
  }

  private static void button(Container parent, String text, Runnable action) {
    JButton b = new JButton(text);
    b.setFocusable(false);
    b.addActionListener(e -> action.run());
    parent.add(b);
  }

  private void bind(String key, Runnable action) {
    String id = "editor." + key;
    getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key), id);
    getActionMap()
        .put(
            id,
            new AbstractAction() {
              public void actionPerformed(ActionEvent e) {
                action.run();
              }
            });
    area.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key), id);
    area.getActionMap().put(id, getActionMap().get(id));
  }

  public RSyntaxTextArea textArea() {
    return area;
  }

  public RTextScrollPane scrollPane() {
    return scroll;
  }

  public void setSource(String content, String mime, String path) {
    area.setText(content);
    area.setCaretPosition(0);
    area.discardAllEdits();
    automaticStyle = styleFor(mime, path);
    language.setSelectedIndex(0);
    updateLanguage();
    result.setText("Ctrl+F to find · Ctrl+H to replace");
  }

  public void setContentHint(String mime, String path) {
    automaticStyle = styleFor(mime, path);
    updateLanguage();
  }

  public static String styleFor(String mime, String path) {
    String m = Objects.requireNonNullElse(mime, "").toLowerCase(Locale.ROOT),
        p = Objects.requireNonNullElse(path, "").toLowerCase(Locale.ROOT).split("\\?", 2)[0];
    if (m.contains("javascript")
        || m.contains("ecmascript")
        || p.endsWith(".js")
        || p.endsWith(".mjs")) return SyntaxConstants.SYNTAX_STYLE_JAVASCRIPT;
    if (m.contains("json") || p.endsWith(".json") || p.endsWith(".map"))
      return SyntaxConstants.SYNTAX_STYLE_JSON;
    if (m.contains("html") || p.endsWith(".html") || p.endsWith(".htm"))
      return SyntaxConstants.SYNTAX_STYLE_HTML;
    if (m.contains("css") || p.endsWith(".css")) return SyntaxConstants.SYNTAX_STYLE_CSS;
    if (m.contains("xml") || p.endsWith(".xml") || p.endsWith(".svg"))
      return SyntaxConstants.SYNTAX_STYLE_XML;
    return SyntaxConstants.SYNTAX_STYLE_NONE;
  }

  private void updateLanguage() {
    area.setSyntaxEditingStyle(
        switch (language.getSelectedIndex()) {
          case 1 -> SyntaxConstants.SYNTAX_STYLE_JAVASCRIPT;
          case 2 -> SyntaxConstants.SYNTAX_STYLE_JSON;
          case 3 -> SyntaxConstants.SYNTAX_STYLE_HTML;
          case 4 -> SyntaxConstants.SYNTAX_STYLE_CSS;
          case 5 -> SyntaxConstants.SYNTAX_STYLE_XML;
          case 6 -> SyntaxConstants.SYNTAX_STYLE_NONE;
          default -> automaticStyle;
        });
  }

  public void applyTheme() {
    Color base = UIManager.getColor("Panel.background");
    boolean dark =
        palette.getSelectedIndex() == 2
            || palette.getSelectedIndex() == 0
                && base != null
                && (base.getRed() * 299 + base.getGreen() * 587 + base.getBlue() * 114) < 128000;
    Font font = area.getFont();
    try (var in =
        RSyntaxTextArea.class.getResourceAsStream("themes/" + (dark ? "dark.xml" : "idea.xml"))) {
      if (in != null) {
        Theme theme = Theme.load(in);
        theme.baseFont = font;
        theme.lineNumberFont = font.getFamily();
        theme.lineNumberFontSize = font.getSize();
        theme.apply(area);
      }
    } catch (IOException e) {
      result.setText("Editor theme could not load; using default colors");
    }
    area.setFont(font);
    scroll.getGutter().setLineNumberFont(font);
    scroll.getGutter().setBorderColor(dark ? new Color(62, 68, 79) : new Color(228, 231, 235));
    matchColor = dark ? new Color(100, 80, 28) : new Color(255, 230, 155);
  }

  private void zoom(int delta) {
    Font font = area.getFont();
    area.setFont(font.deriveFont((float) Math.max(10, Math.min(28, font.getSize() + delta))));
    scroll.getGutter().setLineNumberFont(area.getFont());
  }

  public void showSearch(boolean replace) {
    search.setVisible(true);
    replaceRow.setVisible(replace);
    replaceLabel.setVisible(replace);
    if (area.getSelectedText() != null && area.getSelectedText().length() < 512)
      find.setText(area.getSelectedText());
    revalidate();
    find.requestFocusInWindow();
    find.selectAll();
  }

  public void hideSearch() {
    search.setVisible(false);
    clearHighlights();
    revalidate();
    area.requestFocusInWindow();
  }

  private SearchContext context(boolean forward) {
    SearchContext c = new SearchContext(find.getText());
    c.setReplaceWith(replacement.getText());
    c.setMatchCase(matchCase.isSelected());
    c.setRegularExpression(regex.isSelected());
    c.setWholeWord(wholeWord.isSelected());
    c.setSearchForward(forward);
    c.setSearchWrap(true);
    c.setMarkAll(false);
    return c;
  }

  private Pattern pattern() {
    String s = regex.isSelected() ? find.getText() : Pattern.quote(find.getText());
    if (wholeWord.isSelected()) s = "\\b(?:" + s + ")\\b";
    return Pattern.compile(
        s, matchCase.isSelected() ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }

  public void findNext(boolean forward) {
    if (find.getText().isEmpty()) {
      showSearch(false);
      return;
    }
    try {
      pattern();
      SearchResult found = SearchEngine.find(area, context(forward));
      markMatches();
      result.setText(
          found.wasFound()
              ? "Match selected" + (found.isWrapped() ? " · wrapped" : "")
              : "No matches");
    } catch (IllegalArgumentException e) {
      clearHighlights();
      result.setText("Invalid search pattern");
    }
  }

  private void markMatches() {
    clearHighlights();
    if (area.getDocument().getLength() > 2 * 1024 * 1024) return;
    Matcher m = pattern().matcher(area.getText());
    while (highlights.size() < 500 && m.find())
      try {
        if (m.end() > m.start())
          highlights.add(
              area.getHighlighter()
                  .addHighlight(
                      m.start(),
                      m.end(),
                      new DefaultHighlighter.DefaultHighlightPainter(matchColor)));
        else break;
      } catch (BadLocationException e) {
        break;
      }
  }

  private void clearHighlights() {
    for (Object h : highlights) area.getHighlighter().removeHighlight(h);
    highlights.clear();
  }

  public void replaceOne() {
    if (find.getText().isEmpty()) return;
    try {
      pattern();
      SearchResult r = SearchEngine.replace(area, context(true));
      result.setText(r.wasFound() ? "Replaced match · Ctrl+Z to undo" : "No matches");
      markMatches();
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      result.setText("Invalid search pattern or replacement group");
    }
  }

  public void replaceAll() {
    if (find.getText().isEmpty()) return;
    try {
      Matcher m = pattern().matcher(area.getText());
      StringBuilder output = new StringBuilder();
      int count = 0;
      String value =
          regex.isSelected()
              ? replacement.getText()
              : Matcher.quoteReplacement(replacement.getText());
      if (value.length() > 8192) throw new IllegalArgumentException("Replacement text is too long");
      while (m.find()) {
        m.appendReplacement(output, value);
        count++;
        if (output.length() > Content.MAX_BODY)
          throw new IllegalArgumentException("Replacement exceeds 16 MiB");
      }
      m.appendTail(output);
      String text = output.toString();
      if (text.getBytes(StandardCharsets.UTF_8).length > Content.MAX_BODY)
        throw new IllegalArgumentException("Replacement exceeds 16 MiB");
      if (count > 0) {
        area.beginAtomicEdit();
        try {
          area.setText(text);
        } finally {
          area.endAtomicEdit();
        }
      }
      result.setText(count + " replacements · Ctrl+Z to undo");
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      result.setText("Replace cancelled: invalid pattern, group or size limit");
    }
  }

  private void updatePosition() {
    try {
      int line = area.getLineOfOffset(area.getCaretPosition());
      position.setText(
          "Ln "
              + (line + 1)
              + ", Col "
              + (area.getCaretPosition() - area.getLineStartOffset(line) + 1)
              + "  ·  "
              + String.format(Locale.ROOT, "%,d", area.getDocument().getLength())
              + " chars");
    } catch (BadLocationException ignored) {
    }
  }

  @Override
  public void close() {
    clearHighlights();
    area.setMarkOccurrences(false);
    area.setCodeFoldingEnabled(false);
    area.clearParsers();
    area.getCaret().setBlinkRate(0);
  }
}
