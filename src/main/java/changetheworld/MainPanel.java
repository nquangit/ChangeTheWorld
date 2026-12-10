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
  private final JComboBox<Rule.ExecutionMode> execution =
      new JComboBox<>(Rule.ExecutionMode.values());
  private final JSpinner responseStatus = new JSpinner(new SpinnerNumberModel(200, 200, 599, 1));
  private final JTextArea responseHeaders = new JTextArea(5, 40);
  private final JPanel responseMetadata = new JPanel(new GridBagLayout());
  private final JLabel executionHint = new JLabel();
  private final JComboBox<Rule.OverrideType> type = new JComboBox<>(Rule.OverrideType.values());
  private final JCheckBox enabled = new JCheckBox("Rule enabled", true),
      query = new JCheckBox("Match query string", true),
      cache = new JCheckBox("Disable cache and conditional/range requests for this rule");
  private final org.fife.ui.rsyntaxtextarea.RSyntaxTextArea inline;
  private final JTextArea activity = new JTextArea();
  private final CodeEditor sourceEditor;
  private final JTabbedPane detailTabs = new JTabbedPane();
  private final JToggleButton rulesToggle = new JToggleButton("Rules", true),
      activityToggle = new JToggleButton("Activity"),
      focusToggle = new JToggleButton("Focus editor");
  private final JLabel scope = new JLabel(), ruleCount = new JLabel();
  private final JPanel sidebar;
  private final JSplitPane masterSplit, verticalSplit;
  private int rulesWidth = 330;
  private final java.beans.PropertyChangeListener themeListener =
      e -> {
        if ("lookAndFeel".equals(e.getPropertyName()))
          SwingUtilities.invokeLater(this::applyEditorTheme);
      };
  private final HttpResponseEditor raw;
  private final JPanel cards = new JPanel(new CardLayout());
  private final JLabel status = new JLabel("Select a rule or Add. Changes take effect after Save.");
  private final javax.swing.Timer timer;
  private UUID editing;
  private boolean loading, dirty;
  private String previousEvents = "";

  public MainPanel(Workspace work) {
    super(new BorderLayout(0, 8));
    this.work = work;
    setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
    raw = work.api.userInterface().createHttpResponseEditor();
    sourceEditor = new CodeEditor(work.api.userInterface().currentEditorFont());
    inline = sourceEditor.textArea();
    table = new RuleTable(model);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setAutoCreateRowSorter(false);
    table.setRowHeight(88);
    table.setShowGrid(false);
    table.setIntercellSpacing(new Dimension(0, 0));
    table.setFillsViewportHeight(true);
    table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
    table.getColumnModel().getColumn(0).setMinWidth(30);
    table.getColumnModel().getColumn(0).setMaxWidth(34);
    table.getColumnModel().getColumn(1).setPreferredWidth(245);
    table.getColumnModel().getColumn(1).setCellRenderer(new RuleCell());
    table.getColumnModel().getColumn(2).setMinWidth(38);
    table.getColumnModel().getColumn(2).setMaxWidth(48);
    global.setSelected(config().enabled());
    debug.setSelected(config().debug());

    JPanel top = new JPanel(new BorderLayout(12, 0));
    JPanel identity = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
    JLabel title = new JLabel("ChangeTheWorld");
    title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
    identity.add(title);
    identity.add(global);
    top.add(identity, BorderLayout.WEST);
    JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
    tools.add(rulesToggle);
    tools.add(activityToggle);
    tools.add(focusToggle);
    JButton options = new JButton("Options ▾");
    options.addActionListener(
        e -> {
          JPopupMenu menu = new JPopupMenu();
          menuItem(menu, "Import JSON…", this::importJson);
          menuItem(menu, "Export JSON…", this::exportJson);
          menu.addSeparator();
          menu.add(debug);
          menu.show(options, 0, options.getHeight());
        });
    tools.add(options);
    top.add(tools, BorderLayout.EAST);
    add(top, BorderLayout.NORTH);
    global.addActionListener(e -> replaceRules(config().rules()));
    debug.addActionListener(e -> replaceRules(config().rules()));

    sidebar = new JPanel(new BorderLayout(0, 6));
    sidebar.setMinimumSize(new Dimension(240, 0));
    sidebar.setPreferredSize(new Dimension(330, 400));
    JPanel listHeader = new JPanel(new BorderLayout());
    ruleCount.setFont(ruleCount.getFont().deriveFont(Font.BOLD));
    listHeader.add(ruleCount, BorderLayout.WEST);
    JPanel listActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 0));
    button(listActions, "Add", () -> newDraft(defaultRule()));
    JButton ruleActions = new JButton("Actions ▾");
    ruleActions.addActionListener(
        e -> {
          JPopupMenu menu = new JPopupMenu();
          menuItem(
              menu,
              "Edit match & options",
              () -> {
                if (selected() != null) detailTabs.setSelectedIndex(1);
              });
          menuItem(menu, "Duplicate", this::duplicate);
          menuItem(menu, "Enable / Disable", this::toggle);
          menu.addSeparator();
          menuItem(menu, "Move up", () -> move(-1));
          menuItem(menu, "Move down", () -> move(1));
          menu.addSeparator();
          menuItem(menu, "Delete…", this::delete);
          menu.show(ruleActions, 0, ruleActions.getHeight());
        });
    listActions.add(ruleActions);
    listHeader.add(listActions, BorderLayout.EAST);
    sidebar.add(listHeader, BorderLayout.NORTH);
    JScrollPane rulesScroll = new JScrollPane(table);
    rulesScroll.setBorder(BorderFactory.createLineBorder(borderColor()));
    sidebar.add(rulesScroll, BorderLayout.CENTER);
    JLabel orderHint = new JLabel("First enabled match wins");
    orderHint.setBorder(BorderFactory.createEmptyBorder(2, 5, 2, 0));
    sidebar.add(orderHint, BorderLayout.SOUTH);

    JPanel detail = new JPanel(new BorderLayout(0, 6));
    detail.setMinimumSize(new Dimension(0, 0));
    JPanel heading = new JPanel(new BorderLayout(8, 4));
    JPanel nameRow = new JPanel(new BorderLayout(8, 0));
    nameRow.add(new JLabel("Rule name"), BorderLayout.WEST);
    nameRow.add(name, BorderLayout.CENTER);
    nameRow.add(enabled, BorderLayout.EAST);
    heading.add(nameRow, BorderLayout.NORTH);
    scope.setMinimumSize(new Dimension(0, 18));
    scope.setBorder(BorderFactory.createEmptyBorder(1, 2, 3, 0));
    heading.add(scope, BorderLayout.SOUTH);
    detail.add(heading, BorderLayout.NORTH);

    cards.add(sourceEditor, Rule.OverrideType.INLINE_BODY.name());
    JPanel files = new JPanel(new BorderLayout(8, 10));
    files.setBorder(BorderFactory.createEmptyBorder(16, 12, 12, 12));
    JPanel fileRow = new JPanel(new BorderLayout(8, 0));
    fileRow.add(file, BorderLayout.CENTER);
    JButton browse = new JButton("Browse…");
    browse.addActionListener(e -> browse());
    fileRow.add(browse, BorderLayout.EAST);
    JPanel fileHeading = new JPanel(new BorderLayout(0, 6));
    fileHeading.add(new JLabel("Linked local file"), BorderLayout.NORTH);
    fileHeading.add(fileRow, BorderLayout.CENTER);
    files.add(fileHeading, BorderLayout.NORTH);
    JTextArea fileHelp =
        new JTextArea(
            "Edit this file in your external editor, then reload the page.\n\n"
                + "The latest bytes are read for every matching response.\n"
                + "Text and binary files are supported, up to 16 MiB.");
    fileHelp.setEditable(false);
    fileHelp.setOpaque(false);
    fileHelp.setFont(getFont());
    files.add(fileHelp, BorderLayout.CENTER);
    cards.add(files, Rule.OverrideType.LOCAL_FILE.name());
    cards.add(raw.uiComponent(), Rule.OverrideType.RAW_HTTP_RESPONSE.name());
    JPanel response = new JPanel(new BorderLayout(0, 4));
    response.setMinimumSize(new Dimension(0, 0));
    JPanel responseOptions = new JPanel(new BorderLayout(12, 0));
    responseOptions.setBorder(BorderFactory.createEmptyBorder(6, 4, 5, 4));
    JPanel kind = new JPanel(new BorderLayout(6, 0));
    kind.add(new JLabel("Override"), BorderLayout.WEST);
    kind.add(type, BorderLayout.CENTER);
    responseOptions.add(kind, BorderLayout.WEST);
    JPanel mime = new JPanel(new BorderLayout(6, 0));
    mime.add(new JLabel("Content-Type"), BorderLayout.WEST);
    mime.add(contentType, BorderLayout.CENTER);
    contentType.setToolTipText("Leave blank to preserve the original media type");
    responseOptions.add(mime, BorderLayout.CENTER);
    JPanel executionRow = new JPanel(new BorderLayout(10, 0));
    JPanel executionChoice = new JPanel(new BorderLayout(6, 0));
    executionChoice.add(new JLabel("Execution"), BorderLayout.WEST);
    executionChoice.add(execution, BorderLayout.CENTER);
    executionRow.add(executionChoice, BorderLayout.WEST);
    executionRow.add(executionHint, BorderLayout.CENTER);
    executionRow.setBorder(BorderFactory.createEmptyBorder(5, 4, 0, 4));
    execution.setName("rule.execution");
    responseStatus.setName("rule.responseStatus");
    responseHeaders.setName("rule.responseHeaders");
    JPanel responseTop = new JPanel(new BorderLayout());
    responseTop.add(executionRow, BorderLayout.NORTH);
    responseTop.add(responseOptions, BorderLayout.SOUTH);
    response.add(responseTop, BorderLayout.NORTH);
    response.add(cards, BorderLayout.CENTER);
    type.setRenderer(
        new DefaultListCellRenderer() {
          @Override
          public Component getListCellRendererComponent(
              JList<?> list, Object value, int index, boolean selected, boolean focus) {
            return super.getListCellRendererComponent(
                list,
                value instanceof Rule.OverrideType t ? typeName(t) : value,
                index,
                selected,
                focus);
          }
        });
    detailTabs.addTab("Response", response);
    detailTabs.addTab("Match & options", matchingPanel());
    detail.add(detailTabs, BorderLayout.CENTER);

    JPanel actions = new JPanel(new BorderLayout(8, 0));
    JPanel saveActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
    JButton save = new JButton("Save");
    save.setBackground(new Color(205, 78, 30));
    save.setForeground(Color.WHITE);
    save.addActionListener(e -> save());
    saveActions.add(save);
    button(
        saveActions,
        "Discard",
        () -> {
          Rule r =
              config().rules().stream()
                  .filter(x -> x.id().equals(editing))
                  .findFirst()
                  .orElse(null);
          load(r == null ? defaultRule() : r);
          selectId(editing);
        });
    actions.add(saveActions, BorderLayout.WEST);
    status.setName("rule.status");
    status.setMinimumSize(new Dimension(0, 20));
    actions.add(status, BorderLayout.CENTER);
    detail.add(actions, BorderLayout.SOUTH);
    bindSave(detail);

    masterSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sidebar, detail);
    masterSplit.setBorder(null);
    masterSplit.setContinuousLayout(true);
    masterSplit.setResizeWeight(0);
    masterSplit.setDividerLocation(330);
    activity.setEditable(false);
    activity.setFont(work.api.userInterface().currentEditorFont());
    activity.setRows(6);
    JPanel activityPanel = new JPanel(new BorderLayout(0, 4));
    activityPanel.setMinimumSize(new Dimension(0, 0));
    JPanel activityHeading = new JPanel(new BorderLayout());
    activityHeading.add(new JLabel("Override activity"), BorderLayout.WEST);
    button(
        activityHeading,
        "Close",
        () -> {
          activityToggle.setSelected(false);
          updateLayout();
        });
    activityPanel.add(activityHeading, BorderLayout.NORTH);
    activityPanel.add(new JScrollPane(activity), BorderLayout.CENTER);
    verticalSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, masterSplit, activityPanel);
    verticalSplit.setResizeWeight(1);
    verticalSplit.setContinuousLayout(true);
    verticalSplit.setBorder(null);
    add(verticalSplit, BorderLayout.CENTER);
    rulesToggle.addActionListener(e -> updateLayout());
    activityToggle.addActionListener(e -> updateLayout());
    focusToggle.addActionListener(
        e -> {
          if (focusToggle.isSelected()) detailTabs.setSelectedIndex(0);
          updateLayout();
        });
    updateLayout();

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
    sourceEditor.addContentListener(this::changed);
    responseHeaders.getDocument().addDocumentListener(listener);
    for (var box : List.of(protocol, mode, type, execution))
      box.addActionListener(
          e -> {
            updateExecutionControls();
            changed();
            ((CardLayout) cards.getLayout())
                .show(cards, ((Rule.OverrideType) type.getSelectedItem()).name());
          });
    for (var box : List.of(enabled, query, cache)) box.addActionListener(e -> changed());
    port.addChangeListener(e -> changed());
    responseStatus.addChangeListener(e -> changed());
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
    updateRuleCount();
    timer =
        new javax.swing.Timer(
            1000,
            e -> {
              if (model.getRowCount() > 0) model.fireTableRowsUpdated(0, model.getRowCount() - 1);
              String events = String.join("\n", work.diagnostics.events());
              if (!events.equals(previousEvents)) {
                activity.setText(events);
                activity.setCaretPosition(activity.getDocument().getLength());
                previousEvents = events;
                activityToggle.setText("Activity (" + work.diagnostics.events().size() + ")");
              }
            });
    timer.start();
    UIManager.addPropertyChangeListener(themeListener);
  }

  private JPanel matchingPanel() {
    JPanel fields = new JPanel(new GridBagLayout());
    fields.setBorder(BorderFactory.createEmptyBorder(12, 12, 16, 12));
    int row = 0;
    field(fields, row++, "Protocol", protocol);
    field(fields, row++, "Destination host", host);
    field(fields, row++, "Destination port", port);
    field(fields, row++, "HTTP method", method);
    field(fields, row++, "Request path", path);
    field(fields, row++, "Matching mode", mode);
    field(fields, row++, "Query string", query);
    field(fields, row, "Cache policy", cache);
    host.setToolTipText("Exact hostname, or a full-match Java regex in REGEX mode");
    path.setToolTipText("Case-sensitive path; regex applies to the full path in REGEX mode");
    JPanel wrapper = new JPanel(new BorderLayout());
    field(responseMetadata, 0, "Response status", responseStatus);
    responseHeaders.setFont(work.api.userInterface().currentEditorFont());
    responseHeaders.setToolTipText(
        "One header per line. Use Raw HTTP response for complete status/header/body control.");
    field(responseMetadata, 1, "Response headers", new JScrollPane(responseHeaders));
    JPanel optionsFields = new JPanel(new BorderLayout());
    optionsFields.add(fields, BorderLayout.NORTH);
    optionsFields.add(responseMetadata, BorderLayout.CENTER);
    wrapper.add(optionsFields, BorderLayout.NORTH);
    JTextArea help =
        new JTextArea(
            "Scope is always restricted by protocol, destination port and HTTP method.\n"
                + "REGEX mode applies only to host and path. Save activates your changes.");
    help.setFont(getFont());
    help.setOpaque(false);
    help.setEditable(false);
    help.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 16));
    wrapper.add(help, BorderLayout.CENTER);
    JPanel panel = new JPanel(new BorderLayout());
    JScrollPane scroll = new JScrollPane(wrapper);
    scroll.setBorder(null);
    panel.add(scroll, BorderLayout.CENTER);
    return panel;
  }

  private static Color borderColor() {
    Color c = UIManager.getColor("Separator.foreground");
    return c == null ? new Color(218, 222, 228) : c;
  }

  private static String typeName(Rule.OverrideType t) {
    return switch (t) {
      case INLINE_BODY -> "Inline body";
      case LOCAL_FILE -> "Local file";
      case RAW_HTTP_RESPONSE -> "Raw HTTP response";
    };
  }

  private static void menuItem(JPopupMenu menu, String title, Runnable action) {
    JMenuItem item = new JMenuItem(title);
    item.addActionListener(e -> action.run());
    menu.add(item);
  }

  private void bindSave(JComponent component) {
    for (String stroke : List.of("control S", "meta S")) {
      component
          .getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
          .put(KeyStroke.getKeyStroke(stroke), "save-rule");
    }
    component
        .getActionMap()
        .put(
            "save-rule",
            new javax.swing.AbstractAction() {
              public void actionPerformed(java.awt.event.ActionEvent e) {
                save();
              }
            });
  }

  private void updateRuleCount() {
    ruleCount.setText("Override rules · " + config().rules().size());
  }

  private void updateScope() {
    String text =
        method.getText()
            + "  "
            + protocol.getSelectedItem()
            + "://"
            + host.getText()
            + ":"
            + port.getValue()
            + path.getText();
    scope.setText(text);
    scope.setToolTipText(text);
    sourceEditor.setContentHint(contentType.getText(), path.getText());
  }

  private void updateExecutionControls() {
    boolean immediate = execution.getSelectedItem() == Rule.ExecutionMode.IMMEDIATE;
    responseMetadata.setVisible(
        immediate && type.getSelectedItem() != Rule.OverrideType.RAW_HTTP_RESPONSE);
    executionHint.setText(
        immediate
            ? "No upstream HTTP request · local errors return 502"
            : "Wait for upstream response, then replace");
    contentType.setToolTipText(
        immediate
            ? "Inline defaults to text/plain; Local File defaults to application/octet-stream"
            : "Leave blank to preserve the original media type");
    revalidate();
  }

  public void applyEditorTheme() {
    sourceEditor.applyTheme();
  }

  private void updateLayout() {
    boolean focus = focusToggle.isSelected(),
        showRules = rulesToggle.isSelected() && !focus,
        showActivity = activityToggle.isSelected() && !focus;
    if (sidebar.isVisible() && !showRules)
      rulesWidth = Math.max(240, masterSplit.getDividerLocation());
    sidebar.setVisible(showRules);
    masterSplit.setDividerSize(showRules ? 7 : 0);
    masterSplit.setDividerLocation(showRules ? rulesWidth : 0);
    verticalSplit.getBottomComponent().setVisible(showActivity);
    verticalSplit.setDividerSize(showActivity ? 7 : 0);
    verticalSplit.setDividerLocation(showActivity ? 0.76 : 1.0);
    rulesToggle.setEnabled(!focus);
    activityToggle.setEnabled(!focus);
    revalidate();
    repaint();
  }

  /** Burp may apply single-line table defaults after this panel has been constructed. */
  static final class RuleTable extends JTable {
    RuleTable(javax.swing.table.TableModel model) {
      super(model);
    }

    private int minimumRuleHeight() {
      Font font = getFont();
      if (font == null) font = UIManager.getFont("Table.font");
      if (font == null) font = new Font(Font.DIALOG, Font.PLAIN, 12);
      int lineHeight =
          Math.max(
              getFontMetrics(font).getHeight(),
              getFontMetrics(font.deriveFont(Font.BOLD)).getHeight());
      Font metadata = font.deriveFont((float) Math.max(11, font.getSize() - 1));
      lineHeight = Math.max(lineHeight, getFontMetrics(metadata).getHeight());
      // Four lines, three layout gaps, vertical padding, and the table row margin.
      return Math.max(88, 4 * lineHeight + 3 + 12 + getRowMargin());
    }

    @Override
    public void setRowHeight(int height) {
      super.setRowHeight(Math.max(height, minimumRuleHeight()));
    }

    @Override
    public void setRowHeight(int row, int height) {
      super.setRowHeight(row, Math.max(height, minimumRuleHeight()));
    }

    @Override
    public void setFont(Font font) {
      super.setFont(font);
      super.setRowHeight(minimumRuleHeight());
    }

    @Override
    public void setRowMargin(int margin) {
      super.setRowMargin(margin);
      super.setRowHeight(Math.max(getRowHeight(), minimumRuleHeight()));
    }
  }

  static final class RuleCell extends JPanel implements javax.swing.table.TableCellRenderer {
    private final JLabel title = new JLabel(),
        target = new JLabel(),
        requestPath = new JLabel(),
        kind = new JLabel();

    RuleCell() {
      super(new GridLayout(4, 1, 0, 1));
      setBorder(BorderFactory.createEmptyBorder(6, 7, 6, 4));
      for (JLabel l : List.of(title, target, requestPath, kind)) {
        l.putClientProperty("html.disable", Boolean.TRUE);
        add(l);
      }
    }

    @Override
    public Component getTableCellRendererComponent(
        JTable table, Object value, boolean selected, boolean focus, int row, int column) {
      Rule r = (Rule) value;
      Font font = table.getFont();
      title.setFont(font.deriveFont(Font.BOLD));
      target.setFont(font);
      requestPath.setFont(font);
      kind.setFont(font.deriveFont((float) Math.max(11, font.getSize() - 1)));
      Color bg = selected ? table.getSelectionBackground() : table.getBackground(),
          fg = selected ? table.getSelectionForeground() : table.getForeground();
      Color secondary = selected ? fg : UIManager.getColor("Label.disabledForeground");
      setBackground(bg);
      title.setForeground(r.enabled() ? fg : secondary);
      for (JLabel l : List.of(target, requestPath, kind)) l.setForeground(secondary);
      title.setText(r.name());
      target.setText(r.method() + "  " + r.host() + ":" + r.port());
      requestPath.setText(r.path());
      kind.setText(
          typeName(r.type())
              + " · "
              + (r.executionMode() == Rule.ExecutionMode.IMMEDIATE ? "Immediate" : r.mode()));
      setToolTipText(r.protocol() + "://" + r.host() + ":" + r.port() + r.path());
      return this;
    }
  }

  private Configuration config() {
    return work.engine.configuration();
  }

  private void changed() {
    if (!loading) {
      updateScope();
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
      execution.setSelectedItem(r.executionMode());
      responseStatus.setValue(r.responseStatus());
      responseHeaders.setText(r.responseHeaders());
      updateExecutionControls();
      sourceEditor.setSource(
          r.type() == Rule.OverrideType.INLINE_BODY ? r.content() : "", r.contentType(), r.path());
      raw.setResponse(
          nativeResponse(
              r.type() == Rule.OverrideType.RAW_HTTP_RESPONSE
                  ? r.content()
                  : "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n"));
      ((CardLayout) cards.getLayout()).show(cards, r.type().name());
      updateScope();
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
    detailTabs.setSelectedIndex(0);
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
      var c = new Configuration(2, global.isSelected(), debug.isSelected(), rules);
      work.update(c);
      model.fireTableDataChanged();
      updateRuleCount();
      selectId(editing);
    } catch (RuntimeException e) {
      error("Configuration rejected: " + e.getMessage());
    }
  }

  private void save() {
    try {
      Rule.OverrideType t = (Rule.OverrideType) type.getSelectedItem();
      if (sourceEditor.isLoading()) {
        status.setText("Editor is still loading");
        return;
      }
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
              cache.isSelected(),
              (Rule.ExecutionMode) execution.getSelectedItem(),
              ((Number) responseStatus.getValue()).intValue(),
              responseHeaders.getText());
      r.compile();
      var rules = new ArrayList<>(config().rules());
      int index = -1;
      for (int i = 0; i < rules.size(); i++) if (rules.get(i).id().equals(r.id())) index = i;
      if (index < 0) rules.add(r);
      else rules.set(index, r);
      var c = new Configuration(2, global.isSelected(), debug.isSelected(), rules);
      work.update(c);
      model.fireTableDataChanged();
      updateRuleCount();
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
                  updateRuleCount();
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
    sourceEditor.close();
    UIManager.removePropertyChangeListener(themeListener);
  }

  private final class RulesTable extends AbstractTableModel {
    private final String[] columns = {"On", "Rule / target", "Hits"};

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
      return c == 0 ? Boolean.class : c == 2 ? Long.class : Rule.class;
    }

    public Object getValueAt(int i, int c) {
      Rule r = config().rules().get(i);
      return switch (c) {
        case 0 -> r.enabled();
        case 1 -> r;
        default -> work.diagnostics.hits(r.id());
      };
    }
  }
}
