package changetheworld;

import changetheworld.ui.TableStyle;
import changetheworld.ui.UiLayout;
import changetheworld.ui.UiTheme;
import java.awt.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/** Project-local import criteria and an explicit, editable selection before any store writes. */
final class ProxyImportPanel extends JPanel implements AutoCloseable {
  private final Workspace work;
  private final String collection;
  private final BiConsumer<List<ProxyImport.Candidate>, ProxyImport.Options> importer;
  private final AtomicLong revision = new AtomicLong();
  private volatile boolean closed;
  private boolean loading = true;
  private final RulesModel rules = new RulesModel();
  final JTable rulesTable = new JTable(rules);
  private final PreviewModel results = new PreviewModel();
  final JTable previewTable = new JTable(results);
  final JComboBox<ProxyImport.Policy> policy = new JComboBox<>(ProxyImport.Policy.values());
  private final JComboBox<String> combination = new JComboBox<>(new String[] {"All rules (AND)", "Any rule (OR)"});
  private final JCheckBox keep = new JCheckBox("Keep existing recordings"),
      scope = new JCheckBox("In Target scope only");
  final JButton previewButton = new JButton("Preview matches"), importButton = new JButton("Import selected");
  final JLabel status = UiTheme.noHtml(new JLabel("Configure rules, then preview matches. No rules = all usable responses."));
  private ProxyImport.Preview current;
  private ProxyImport.Options previewOptions;

  ProxyImportPanel(Workspace work, String collection, ProxyImport.Options options,
      BiConsumer<List<ProxyImport.Candidate>, ProxyImport.Options> importer) {
    super(new BorderLayout(0, 8));
    this.work = work;
    this.collection = collection;
    this.importer = importer;
    setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
    rulesTable.setName("offline.importRules");
    rulesTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
    rulesTable.getColumnModel().getColumn(0).setMaxWidth(45);
    rulesTable.getColumnModel().getColumn(1).setPreferredWidth(170);
    rulesTable.getColumnModel().getColumn(4).setPreferredWidth(300);
    rulesTable.getColumnModel().getColumn(1).setCellEditor(
        new DefaultCellEditor(new JComboBox<>(ProxyImport.Field.values())));
    rulesTable.getColumnModel().getColumn(3).setCellEditor(
        new DefaultCellEditor(new JComboBox<>(MatchCondition.Operator.values())));
    plainTable(rulesTable);
    rulesTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
      { UiTheme.noHtml(this); }
      @Override public Component getTableCellRendererComponent(JTable table, Object value,
          boolean selected, boolean focus, int row, int column) {
        Object label = value instanceof MatchCondition.Operator op
            ? switch (op) { case EXISTS -> "Exists"; case EQUALS -> "Equals";
              case CONTAINS -> "Contains"; case REGEX -> "Regex"; } : value;
        Component cell = super.getTableCellRendererComponent(table, label, selected, focus, row, column);
        cell.setEnabled(table.isCellEditable(row, column));
        return cell;
      }
    });
    JButton add = new JButton("Add rule"), remove = new JButton("Remove rule");
    add.addActionListener(e -> {
      finishRuleEditing();
      if (rules.rows.size() >= 32) { status.setText("At most 32 import rules."); return; }
      rules.rows.add(new RuleRow(new ProxyImport.Rule(ProxyImport.Field.RESPONSE_STATUS, "",
          MatchCondition.Operator.EQUALS, "200", false)));
      rules.fireTableDataChanged();
      rulesTable.setRowSelectionInterval(rules.rows.size() - 1, rules.rows.size() - 1);
      invalidatePreview();
    });
    remove.addActionListener(e -> {
      int selected = rulesTable.getSelectedRow();
      if (selected < 0) return;
      int row = rulesTable.convertRowIndexToModel(selected);
      if (rulesTable.isEditing()) rulesTable.getCellEditor().cancelCellEditing();
      rules.rows.remove(row);
      rules.fireTableDataChanged();
      invalidatePreview();
    });
    JComboBox<String> presets = new JComboBox<>(new String[] {
        "Add preset…", "Successful responses (2xx)", "JSON responses", "Non-empty response body"});
    presets.addActionListener(e -> {
      int selected = presets.getSelectedIndex();
      if (selected == 0) return;
      finishRuleEditing();
      if (rules.rows.size() < 32) {
        ProxyImport.Rule rule = switch (selected) {
          case 1 -> new ProxyImport.Rule(ProxyImport.Field.RESPONSE_STATUS, "", MatchCondition.Operator.REGEX, "^2\\d\\d$", false);
          case 2 -> new ProxyImport.Rule(ProxyImport.Field.CONTENT_TYPE, "", MatchCondition.Operator.REGEX, "(?i)application/(?:[a-z0-9.+-]+\\+)?json", false);
          default -> new ProxyImport.Rule(ProxyImport.Field.RESPONSE_BODY, "", MatchCondition.Operator.EXISTS, "", false);
        };
        rules.rows.add(new RuleRow(rule));
        rules.fireTableDataChanged();
        invalidatePreview();
      }
      presets.setSelectedIndex(0);
    });
    JPanel ruleSection = new JPanel(new BorderLayout(0, 5));
    ruleSection.add(UiLayout.toolbar(UiLayout.group("Match", combination),
        UiLayout.group("", add, remove, presets)), BorderLayout.NORTH);
    JScrollPane ruleScroll = new JScrollPane(rulesTable);
    ruleScroll.setColumnHeaderView(rulesTable.getTableHeader());
    ruleScroll.setPreferredSize(new Dimension(800, 140));
    ruleSection.add(ruleScroll, BorderLayout.CENTER);
    JLabel help = new JLabel("Name: headers/parameters only. Values are case-sensitive; regex searches (use (?i) for ignore-case). Bodies: first 64 KiB UTF-8.");
    help.setToolTipText("Response body rules decode gzip/deflate. Unsupported encodings or unavailable data do not match, including NOT rules.");
    ruleSection.add(help, BorderLayout.SOUTH);

    JPanel settings = new JPanel(new BorderLayout(0, 5));
    settings.add(UiLayout.toolbar(UiLayout.group("Source: Proxy history · original upstream responses"),
        UiLayout.group("", scope)), BorderLayout.NORTH);
    settings.add(UiLayout.section("Import rules", ruleSection), BorderLayout.CENTER);
    settings.add(UiLayout.toolbar(UiLayout.group("Repeated requests", policy),
        UiLayout.group("", keep, previewButton)), BorderLayout.SOUTH);
    add(settings, BorderLayout.NORTH);

    previewTable.setName("offline.importPreview");
    previewTable.setAutoCreateRowSorter(true);
    previewTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    previewTable.getColumnModel().getColumn(0).setMaxWidth(55);
    previewTable.getColumnModel().getColumn(2).setPreferredWidth(120);
    previewTable.getColumnModel().getColumn(5).setPreferredWidth(260);
    plainTable(previewTable);
    TableStyle.rightAlign(previewTable, 1, 6, 8);
    JPanel previewSection = new JPanel(new BorderLayout(0, 4));
    previewSection.add(UiTheme.noHtml(new JLabel("Destination: " + collection
        + " · choose one response per method, URL and request body")), BorderLayout.NORTH);
    JScrollPane previewScroll = new JScrollPane(previewTable);
    previewScroll.setColumnHeaderView(previewTable.getTableHeader());
    previewSection.add(previewScroll, BorderLayout.CENTER);
    add(UiLayout.section("Preview and selection", previewSection), BorderLayout.CENTER);
    JPanel footer = new JPanel(new BorderLayout(8, 0));
    footer.add(status, BorderLayout.CENTER);
    footer.add(importButton, BorderLayout.EAST);
    add(footer, BorderLayout.SOUTH);
    importButton.setEnabled(false);
    importButton.addActionListener(e -> {
      try { finishRuleEditing(); }
      catch (RuntimeException invalid) { status.setText(invalid.getMessage()); return; }
      if (current == null || closed || selectedCandidates().isEmpty()) return;
      importButton.setEnabled(false);
      importer.accept(selectedCandidates(), previewOptions);
    });
    previewButton.addActionListener(e -> preview());
    combination.addActionListener(e -> invalidatePreview());
    policy.addActionListener(e -> invalidatePreview());
    keep.addActionListener(e -> invalidatePreview());
    scope.addActionListener(e -> invalidatePreview());
    options.rules().forEach(rule -> rules.rows.add(new RuleRow(rule)));
    combination.setSelectedIndex(options.matchAny() ? 1 : 0);
    policy.setSelectedItem(options.policy());
    keep.setSelected(options.keepExisting());
    scope.setSelected(options.inScopeOnly());
    loading = false;
  }

  private static void plainTable(JTable table) {
    TableStyle.apply(table);
    table.setDefaultRenderer(Object.class, UiTheme.noHtml(new DefaultTableCellRenderer()));
  }

  private void finishRuleEditing() {
    if (rulesTable.isEditing() && !rulesTable.getCellEditor().stopCellEditing())
      throw new IllegalArgumentException("Finish editing the import rule first");
  }

  private ProxyImport.Options options() {
    finishRuleEditing();
    return new ProxyImport.Options(rules.rows.stream().map(RuleRow::rule).toList(),
        combination.getSelectedIndex() == 1, (ProxyImport.Policy) policy.getSelectedItem(),
        keep.isSelected(), scope.isSelected());
  }

  private void invalidatePreview() {
    if (loading || closed) return;
    revision.incrementAndGet();
    current = null;
    results.rows = List.of();
    results.chosen.clear();
    results.fireTableDataChanged();
    importButton.setEnabled(false);
    previewButton.setEnabled(true);
    status.setText("Options changed. Preview matches before importing.");
  }

  private void preview() {
    ProxyImport.Options options;
    try { options = options(); }
    catch (RuntimeException invalid) { status.setText(invalid.getMessage()); return; }
    invalidatePreview();
    long token = revision.incrementAndGet();
    previewButton.setEnabled(false);
    status.setText("Filtering Proxy history…");
    work.background(() -> {
      try {
        ReplayStore store = work.replayer.store();
        if (store == null || !store.collections().contains(collection))
          throw new IllegalStateException("Destination collection is unavailable");
        ProxyImport.Preview result = ProxyImport.collect(work.api, options, store.exchanges(collection),
            () -> closed || work.isClosed() || revision.get() != token);
        if (closed || revision.get() != token) return;
        ProjectStore project = work.store();
        if (project != null) project.saveProxyImport(options);
        work.onEdt(() -> {
          if (!closed && revision.get() == token) present(result, options);
        });
      } catch (CancellationException cancelled) {
        // A newer criteria revision or unload supersedes this result.
      } catch (RuntimeException error) {
        work.onEdt(() -> {
          if (closed || revision.get() != token) return;
          status.setText("Preview failed: " + error.getMessage());
          previewButton.setEnabled(true);
        });
      }
    });
  }

  void present(ProxyImport.Preview preview, ProxyImport.Options options) {
    if (closed) return;
    current = preview;
    previewOptions = options;
    results.rows = preview.matches();
    results.chosen.clear();
    results.chosen.addAll(preview.selectedIds());
    results.fireTableDataChanged();
    previewButton.setEnabled(true);
    updateSelection();
  }

  List<ProxyImport.Candidate> selectedCandidates() {
    return results.rows.stream().filter(item -> results.chosen.contains(item.id())).toList();
  }

  private void updateSelection() {
    int count = results.chosen.size();
    importButton.setEnabled(!closed && count > 0);
    status.setText(current.matches().size() + " matched · " + current.filtered() + " filtered · "
        + current.unusable() + " unavailable · " + count + " selected"
        + (current.capped() ? " · first " + ProxyImport.MAX_ITEMS + " matches only; narrow the rules" : ""));
  }

  @Override public void close() {
    closed = true;
    revision.incrementAndGet();
    importButton.setEnabled(false);
    previewButton.setEnabled(false);
  }

  private static final class RuleRow {
    boolean not;
    ProxyImport.Field field;
    String name, value;
    MatchCondition.Operator operator;
    RuleRow(ProxyImport.Rule rule) {
      not = rule.negate(); field = rule.field(); name = rule.name(); operator = rule.operator(); value = rule.value();
    }
    ProxyImport.Rule rule() { return new ProxyImport.Rule(field, name, operator, value, not); }
  }

  private final class RulesModel extends AbstractTableModel {
    final List<RuleRow> rows = new ArrayList<>();
    final String[] columns = {"NOT", "Field", "Name", "Operator", "Value"};
    @Override public int getRowCount() { return rows.size(); }
    @Override public int getColumnCount() { return columns.length; }
    @Override public String getColumnName(int column) { return columns[column]; }
    @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : Object.class; }
    @Override public boolean isCellEditable(int row, int column) {
      return column == 2 ? rows.get(row).field.named()
          : column != 4 || rows.get(row).operator != MatchCondition.Operator.EXISTS;
    }
    @Override public Object getValueAt(int row, int column) {
      RuleRow value = rows.get(row);
      return switch (column) {
        case 0 -> value.not; case 1 -> value.field; case 2 -> value.field.named() ? value.name : "";
        case 3 -> value.operator; default -> value.operator == MatchCondition.Operator.EXISTS ? "" : value.value;
      };
    }
    @Override public void setValueAt(Object value, int row, int column) {
      RuleRow item = rows.get(row);
      switch (column) {
        case 0 -> item.not = Boolean.TRUE.equals(value);
        case 1 -> item.field = (ProxyImport.Field) value;
        case 2 -> item.name = Objects.toString(value, "");
        case 3 -> item.operator = (MatchCondition.Operator) value;
        case 4 -> item.value = Objects.toString(value, "");
        default -> throw new IllegalArgumentException();
      }
      fireTableRowsUpdated(row, row);
      invalidatePreview();
    }
  }

  private final class PreviewModel extends AbstractTableModel {
    List<ProxyImport.Candidate> rows = List.of();
    final Set<Integer> chosen = new HashSet<>();
    final DateTimeFormatter time = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    final String[] columns = {"Import", "ID", "Captured", "Method", "Host", "Path / query", "Status", "Type", "Body bytes", "Existing"};
    @Override public int getRowCount() { return rows.size(); }
    @Override public int getColumnCount() { return columns.length; }
    @Override public String getColumnName(int column) { return columns[column]; }
    @Override public Class<?> getColumnClass(int column) {
      return column == 0 ? Boolean.class : column == 1 || column == 6 || column == 8 ? Integer.class : String.class;
    }
    @Override public boolean isCellEditable(int row, int column) {
      return column == 0 && !closed && current != null
          && (!previewOptions.keepExisting() || !current.existingKeys().contains(rows.get(row).key()));
    }
    @Override public Object getValueAt(int row, int column) {
      var item = rows.get(row);
      return switch (column) {
        case 0 -> chosen.contains(item.id()); case 1 -> item.id(); case 2 -> time.format(item.time());
        case 3 -> item.key().method(); case 4 -> item.key().host(); case 5 -> item.key().path();
        case 6 -> (int) item.response().statusCode();
        case 7 -> Objects.requireNonNullElse(item.response().headerValue("Content-Type"), "");
        case 8 -> item.response().body().length();
        default -> current.existingKeys().contains(item.key()) ? "Yes" : "";
      };
    }
    @Override public void setValueAt(Object value, int row, int column) {
      if (!isCellEditable(row, column)) return;
      var item = rows.get(row);
      if (Boolean.TRUE.equals(value)) {
        rows.stream().filter(other -> other.key().equals(item.key())).forEach(other -> chosen.remove(other.id()));
        chosen.add(item.id());
      } else chosen.remove(item.id());
      fireTableDataChanged();
      updateSelection();
    }
  }
}
