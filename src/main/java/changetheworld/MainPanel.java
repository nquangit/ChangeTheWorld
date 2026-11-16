package changetheworld;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.table.AbstractTableModel;

public final class MainPanel extends JPanel implements AutoCloseable {
  private final Workspace work;
  private final JTable table;
  private final RulesTable model = new RulesTable();
  private final JCheckBox global = new JCheckBox("Enable overrides"),
      debug = new JCheckBox("Debug diagnostics");
  private final JTextField name = new JTextField(),
      host = new JTextField(),
      method = new JTextField("GET"),
      path = new JTextField("/"),
      file = new JTextField(),
      contentType = new JTextField();
  private final JComboBox<String> protocol = new JComboBox<>(new String[] {"https", "http"});
  private final JSpinner port = new JSpinner(new SpinnerNumberModel(443, 1, 65535, 1));
  private final JComboBox<Rule.MatchMode> mode = new JComboBox<>(Rule.MatchMode.values());
  private final JComboBox<Rule.OverrideType> type = new JComboBox<>(Rule.OverrideType.values());
  private final JCheckBox enabled = new JCheckBox("Rule enabled", true),
      query = new JCheckBox("Match query string", true),
      cache = new JCheckBox("Disable cache and conditional/range requests for this rule");
  private final JTextArea inline = new JTextArea(), activity = new JTextArea();
  private final HttpResponseEditor raw;
  private final JPanel cards = new JPanel(new CardLayout());
  private final JLabel status = new JLabel("Select a rule or Add. Changes take effect after Save.");
  private final javax.swing.Timer timer;
  private UUID editing;
  private boolean loading, dirty;
  private String previousEvents = "";

  public MainPanel(Workspace work) {
    super(new BorderLayout(6, 6));
    this.work = work;
    raw = work.api.userInterface().createHttpResponseEditor();
    table = new JTable(model);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setAutoCreateRowSorter(false);
    var toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT));
    global.setSelected(config().enabled());
    debug.setSelected(config().debug());
    toolbar.add(global);
    toolbar.add(debug);
    button(toolbar, "Add", () -> newDraft(defaultRule()));
    button(
        toolbar,
        "Edit",
        () -> {
          if (selected() != null) load(selected());
        });
    button(toolbar, "Delete", this::delete);
    button(toolbar, "Duplicate", this::duplicate);
    button(toolbar, "Enable / Disable", this::toggle);
    button(toolbar, "Up", () -> move(-1));
    button(toolbar, "Down", () -> move(1));
    button(toolbar, "Import JSON", this::importJson);
    button(toolbar, "Export JSON", this::exportJson);
    add(toolbar, BorderLayout.NORTH);
    global.addActionListener(e -> replaceRules(config().rules()));
    debug.addActionListener(e -> replaceRules(config().rules()));
    JPanel fields = new JPanel(new GridBagLayout());
    int row = 0;
    field(fields, row++, "Name", name);
    field(fields, row++, "Protocol", protocol);
    field(fields, row++, "Host (regex in REGEX mode)", host);
    field(fields, row++, "Port", port);
    field(fields, row++, "HTTP method", method);
    field(fields, row++, "Path (regex in REGEX mode)", path);
    field(fields, row++, "Matching mode", mode);
    field(fields, row++, "Query", query);
    field(fields, row++, "State", enabled);
    field(fields, row++, "Override type", type);
    field(fields, row++, "Content-Type (blank preserves)", contentType);
    field(fields, row, "Cache", cache);
    inline.setFont(work.api.userInterface().currentEditorFont());
    inline.setTabSize(2);
    cards.add(new JScrollPane(inline), Rule.OverrideType.INLINE_BODY.name());
    JPanel files = new JPanel(new BorderLayout(6, 6));
    var fileRow = new JPanel(new BorderLayout(6, 6));
    fileRow.add(file, BorderLayout.CENTER);
    JButton browse = new JButton("Browse…");
    browse.addActionListener(e -> browse());
    fileRow.add(browse, BorderLayout.EAST);
    files.add(fileRow, BorderLayout.NORTH);
    files.add(
        new JLabel(
            "Current bytes are read on every hit; maximum 16 MiB. File contents are never"
                + " executed."),
        BorderLayout.CENTER);
    cards.add(files, Rule.OverrideType.LOCAL_FILE.name());
    cards.add(raw.uiComponent(), Rule.OverrideType.RAW_HTTP_RESPONSE.name());
    var detail = new JPanel(new BorderLayout(4, 4));
    detail.add(fields, BorderLayout.NORTH);
    detail.add(cards, BorderLayout.CENTER);
    var actions = new JPanel(new FlowLayout(FlowLayout.LEFT));
    button(actions, "Save", this::save);
    button(
        actions,
        "Discard",
        () -> {
          Rule r =
              config().rules().stream()
                  .filter(x -> x.id().equals(editing))
                  .findFirst()
                  .orElse(null);
          if (r == null) load(defaultRule());
          else load(r);
        });
    actions.add(status);
    detail.add(actions, BorderLayout.SOUTH);
    var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(table), detail);
    split.setResizeWeight(0.40);
    activity.setEditable(false);
    activity.setRows(6);
    activity.setFont(work.api.userInterface().currentEditorFont());
    var vertical = new JSplitPane(JSplitPane.VERTICAL_SPLIT, split, new JScrollPane(activity));
    vertical.setResizeWeight(0.82);
    add(vertical, BorderLayout.CENTER);
    DocumentListener listener =
        new DocumentListener() {
          public void insertUpdate(DocumentEvent e) {
            changed();
          }

          public void removeUpdate(DocumentEvent e) {
            changed();
          }

          public void changedUpdate(DocumentEvent e) {
            changed();
          }
        };
    for (JTextField f : List.of(name, host, method, path, file, contentType))
      f.getDocument().addDocumentListener(listener);
    inline.getDocument().addDocumentListener(listener);
    for (var box : List.of(protocol, mode, type))
      box.addActionListener(
          e -> {
            changed();
            ((CardLayout) cards.getLayout())
                .show(cards, ((Rule.OverrideType) type.getSelectedItem()).name());
          });
    for (var box : List.of(enabled, query, cache)) box.addActionListener(e -> changed());
    port.addChangeListener(e -> changed());
    table
        .getSelectionModel()
        .addListSelectionListener(
            e -> {
              if (!e.getValueIsAdjusting()
                  && !loading
                  && selected() != null
                  && !selected().id().equals(editing)) {
                if (confirmDiscard()) load(selected());
                else selectId(editing);
              }
            });
    load(defaultRule());
    timer =
        new javax.swing.Timer(
            1000,
            e -> {
              model.fireTableRowsUpdated(0, Math.max(0, model.getRowCount() - 1));
              String events = String.join("\n", work.diagnostics.events());
              if (!events.equals(previousEvents)) {
                activity.setText(events);
                activity.setCaretPosition(activity.getDocument().getLength());
                previousEvents = events;
              }
            });
    timer.start();
  }

  private Configuration config() {
    return work.engine.configuration();
  }

  private void changed() {
    if (!loading) {
      dirty = true;
      status.setText("Unsaved changes — Save or Discard");
    }
  }

  private boolean confirmDiscard() {
    return !(dirty || raw.isModified())
        || JOptionPane.showConfirmDialog(
                this,
                "Discard unsaved rule changes?",
                "ChangeTheWorld",
                JOptionPane.OK_CANCEL_OPTION)
            == JOptionPane.OK_OPTION;
  }

  private static void field(JPanel panel, int row, String label, Component component) {
    GridBagConstraints c = new GridBagConstraints();
    c.gridy = row;
    c.gridx = 0;
    c.anchor = GridBagConstraints.WEST;
    c.insets = new Insets(2, 5, 2, 5);
    panel.add(new JLabel(label), c);
    c.gridx = 1;
    c.weightx = 1;
    c.fill = GridBagConstraints.HORIZONTAL;
    panel.add(component, c);
  }

  private static void button(Container panel, String label, Runnable action) {
    JButton b = new JButton(label);
    b.addActionListener(e -> action.run());
    panel.add(b);
  }

  public void error(String text) {
    JOptionPane.showMessageDialog(this, text, "ChangeTheWorld", JOptionPane.ERROR_MESSAGE);
  }

  private Rule defaultRule() {
    return new Rule(
        UUID.randomUUID(),
        true,
        "New override",
        "https",
        "example.test",
        443,
        "GET",
        "/",
        true,
        Rule.MatchMode.EXACT,
        Rule.OverrideType.INLINE_BODY,
        "",
        "",
        "",
        false);
  }

  private Rule selected() {
    int i = table.getSelectedRow();
    return i < 0 || i >= config().rules().size() ? null : config().rules().get(i);
  }

  private void selectId(UUID id) {
    loading = true;
    try {
      table.clearSelection();
      for (int i = 0; i < config().rules().size(); i++)
        if (config().rules().get(i).id().equals(id)) {
          table.setRowSelectionInterval(i, i);
          break;
        }
    } finally {
      loading = false;
    }
  }

  private void load(Rule r) {
    loading = true;
    try {
      editing = r.id();
      name.setText(r.name());
      host.setText(r.host());
      method.setText(r.method());
      path.setText(r.path());
      file.setText(r.file());
      contentType.setText(r.contentType());
      protocol.setSelectedItem(r.protocol());
      port.setValue(r.port());
      mode.setSelectedItem(r.mode());
      type.setSelectedItem(r.type());
      enabled.setSelected(r.enabled());
      query.setSelected(r.matchQuery());
      cache.setSelected(r.noCache());
      inline.setText(r.type() == Rule.OverrideType.INLINE_BODY ? r.content() : "");
      raw.setResponse(
          nativeResponse(
              r.type() == Rule.OverrideType.RAW_HTTP_RESPONSE
                  ? r.content()
                  : "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n"));
      ((CardLayout) cards.getLayout()).show(cards, r.type().name());
      dirty = false;
      status.setText("Save activates this rule. Discard restores saved values.");
    } finally {
      loading = false;
    }
  }

  public void newDraft(Rule r) {
    newDraft(r, null);
  }

  public void newDraft(Rule r, String rawSeed) {
    if (!confirmDiscard()) return;
    selectId(null);
    load(r);
    if (rawSeed != null) raw.setResponse(nativeResponse(rawSeed));
    dirty = true;
    status.setText("New rule — review scope and Save to activate");
    focusTab();
  }

  public void focusTab() {
    Component child = this;
    for (Container parent = getParent(); parent != null; parent = parent.getParent()) {
      if (parent instanceof JTabbedPane tabs) tabs.setSelectedComponent(child);
      child = parent;
    }
    requestFocusInWindow();
  }

  private void replaceRules(List<Rule> rules) {
    try {
      var c = new Configuration(1, global.isSelected(), debug.isSelected(), rules);
      work.update(c);
      model.fireTableDataChanged();
      selectId(editing);
    } catch (RuntimeException e) {
      error("Configuration rejected: " + e.getMessage());
    }
  }

  private void save() {
    try {
      Rule.OverrideType t = (Rule.OverrideType) type.getSelectedItem();
      String content = t == Rule.OverrideType.RAW_HTTP_RESPONSE ? rawText() : inline.getText();
      Rule r =
          new Rule(
              editing,
              enabled.isSelected(),
              name.getText(),
              (String) protocol.getSelectedItem(),
              host.getText(),
              ((Number) port.getValue()).intValue(),
              method.getText(),
              path.getText(),
              query.isSelected(),
              (Rule.MatchMode) mode.getSelectedItem(),
              t,
              content,
              file.getText(),
              contentType.getText(),
              cache.isSelected());
      r.compile();
      var rules = new ArrayList<>(config().rules());
      int index = -1;
      for (int i = 0; i < rules.size(); i++) if (rules.get(i).id().equals(r.id())) index = i;
      if (index < 0) rules.add(r);
      else rules.set(index, r);
      var c = new Configuration(1, global.isSelected(), debug.isSelected(), rules);
      work.update(c);
      model.fireTableDataChanged();
      load(r);
      selectId(r.id());
    } catch (RuntimeException e) {
      error("Rule not saved: " + e.getMessage());
    }
  }

  private static HttpResponse nativeResponse(String text) {
    return HttpResponse.httpResponse(ByteArray.byteArray(text.getBytes(StandardCharsets.UTF_8)));
  }

  private String rawText() {
    HttpResponse r = raw.getResponse();
    if (r == null) throw new IllegalArgumentException("Raw response is empty");
    if (r.toByteArray().length() > Content.MAX_BODY)
      throw new IllegalArgumentException("Raw response exceeds 16 MiB");
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
          .decode(java.nio.ByteBuffer.wrap(r.toByteArray().getBytes()))
          .toString();
    } catch (java.nio.charset.CharacterCodingException e) {
      throw new IllegalArgumentException(
          "Raw body must be UTF-8 text; use Local File for binary content");
    }
  }

  private void delete() {
    Rule r = selected();
    if (r == null || !confirmDiscard()) return;
    if (JOptionPane.showConfirmDialog(
            this, "Delete selected rule?", "ChangeTheWorld", JOptionPane.OK_CANCEL_OPTION)
        != JOptionPane.OK_OPTION) return;
    var rules = new ArrayList<>(config().rules());
    rules.remove(r);
    replaceRules(rules);
    load(defaultRule());
  }

  private void duplicate() {
    Rule r = selected();
    if (r != null) newDraft(r.withId(UUID.randomUUID(), r.name() + " (copy)"));
  }

  private void toggle() {
    Rule r = selected();
    if (r == null || !confirmDiscard()) return;
    var rules = new ArrayList<>(config().rules());
    var updated = r.withEnabled(!r.enabled());
    rules.set(rules.indexOf(r), updated);
    replaceRules(rules);
    load(updated);
  }

  private void move(int delta) {
    Rule r = selected();
    if (r == null) return;
    var rules = new ArrayList<>(config().rules());
    int i = rules.indexOf(r), j = i + delta;
    if (j < 0 || j >= rules.size()) return;
    Collections.swap(rules, i, j);
    replaceRules(rules);
  }

  private void browse() {
    JFileChooser chooser = new JFileChooser();
    if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
      file.setText(chooser.getSelectedFile().getAbsolutePath());
  }

  private Path choose(boolean save) {
    JFileChooser c = new JFileChooser();
    return (save ? c.showSaveDialog(this) : c.showOpenDialog(this)) == JFileChooser.APPROVE_OPTION
        ? c.getSelectedFile().toPath().toAbsolutePath()
        : null;
  }

  private boolean overwrite(Path p) {
    return JOptionPane.showConfirmDialog(
            this,
            "Write configuration to this file (replace it if it exists)?",
            "ChangeTheWorld",
            JOptionPane.OK_CANCEL_OPTION)
        == JOptionPane.OK_OPTION;
  }

  private void importJson() {
    if (!confirmDiscard()) return;
    Path p = choose(false);
    if (p == null) return;
    if (JOptionPane.showConfirmDialog(
            this,
            "Import replaces all saved rules and engine settings. Continue?",
            "ChangeTheWorld",
            JOptionPane.OK_CANCEL_OPTION)
        != JOptionPane.OK_OPTION) return;
    work.background(
        () -> {
          try {
            Configuration c =
                Configuration.fromJson(
                    new String(
                        Content.readFile(p, Configuration.MAX_JSON), StandardCharsets.UTF_8));
            work.onEdt(
                () -> {
                  work.update(c);
                  global.setSelected(c.enabled());
                  debug.setSelected(c.debug());
                  model.fireTableDataChanged();
                  load(defaultRule());
                });
          } catch (Exception e) {
            work.onEdt(
                () ->
                    error(
                        "Import failed: invalid, unreadable or oversized configuration. Existing"
                            + " rules retained."));
          }
        });
  }

  private void exportJson() {
    Path p = choose(true);
    if (p == null || !overwrite(p)) return;
    Configuration snapshot = config();
    work.background(
        () -> {
          try {
            Files.writeString(p, snapshot.toJson(), StandardCharsets.UTF_8);
            work.diagnostics.message("Configuration exported by user", false);
          } catch (Exception e) {
            work.onEdt(() -> error("Export failed. Check size and write permissions."));
          }
        });
  }

  @Override
  public void close() {
    timer.stop();
  }

  private final class RulesTable extends AbstractTableModel {
    private final String[] columns = {
      "Enabled", "Name", "Host", "Method", "Path", "Override type", "Hits"
    };

    public int getRowCount() {
      return config().rules().size();
    }

    public int getColumnCount() {
      return columns.length;
    }

    public String getColumnName(int c) {
      return columns[c];
    }

    public Class<?> getColumnClass(int c) {
      return c == 0 ? Boolean.class : c == 6 ? Long.class : String.class;
    }

    public Object getValueAt(int i, int c) {
      Rule r = config().rules().get(i);
      return switch (c) {
        case 0 -> r.enabled();
        case 1 -> r.name();
        case 2 -> r.host() + ":" + r.port();
        case 3 -> r.method();
        case 4 -> r.path();
        case 5 -> r.type().toString();
        default -> work.diagnostics.hits(r.id());
      };
    }
  }
}
