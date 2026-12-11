package changetheworld;

import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.message.HttpRequestResponse;
import java.awt.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;

/** Offline tab: collection, mode, imports, recorded exchanges and the Strict-mode missing list. */
final class CollectionsPanel extends JPanel {
  static final String PIN_IP = "127.0.0.1";
  private final Workspace work;
  private final Replayer replayer;
  private final JComboBox<Replay.Mode> mode = new JComboBox<>(Replay.Mode.values());
  private final JComboBox<String> collection = new JComboBox<>();
  private final JCheckBox proxy = new JCheckBox("Proxy"), repeater = new JCheckBox("Repeater");
  private final JCheckBox record = new JCheckBox("Record misses (Hybrid)");
  private final JTextField ignored = new JTextField(18), filter = new JTextField(20);
  private final ExchangeModel model = new ExchangeModel();
  private final JTable table = new JTable(model);
  private final DefaultListModel<String> missing = new DefaultListModel<>();
  private final JLabel usage = new JLabel(" "), status = new JLabel(" ");
  private final javax.swing.Timer refresh;
  private long seen = -1;
  private final ReplayEdits edits =
      new ReplayEdits(java.nio.file.Path.of(System.getProperty("user.home"), "ChangeTheWorld", "edits"));
  private final java.util.concurrent.atomic.AtomicBoolean applying =
      new java.util.concurrent.atomic.AtomicBoolean();
  private boolean loading;

  CollectionsPanel(Workspace work) {
    super(new BorderLayout(8, 8));
    this.work = work;
    this.replayer = work.replayer;
    setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

    JPanel top = new JPanel(new GridLayout(2, 1, 0, 4));
    JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    row1.add(new JLabel("Mode"));
    row1.add(mode);
    row1.add(new JLabel("  Collection"));
    row1.add(collection);
    row1.add(button("New", this::newCollection));
    row1.add(button("Rename", this::renameCollection));
    row1.add(button("Delete", this::deleteCollection));
    row1.add(new JLabel("  "));
    row1.add(button("Go offline", this::goOffline));
    row1.add(button("Back online", this::backOnline));
    JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    row2.add(new JLabel("Tools"));
    row2.add(proxy);
    row2.add(repeater);
    row2.add(record);
    row2.add(new JLabel("  Ignored query params"));
    row2.add(ignored);
    top.add(row1);
    top.add(row2);
    add(top, BorderLayout.NORTH);
    mode.addActionListener(e -> save());
    collection.addActionListener(e -> save());
    proxy.addActionListener(e -> save());
    repeater.addActionListener(e -> save());
    record.addActionListener(e -> save());
    ignored.addActionListener(e -> save());
    ignored.setToolTipText("Comma-separated; these parameters are ignored when matching (press Enter)");
    mode.setToolTipText("Only hosts present in the collection are affected");

    TableRowSorter<ExchangeModel> sorter = new TableRowSorter<>(model);
    table.setRowSorter(sorter);
    filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
      void apply() {
        String text = filter.getText().trim();
        sorter.setRowFilter(text.isEmpty() ? null
            : RowFilter.regexFilter("(?i)" + java.util.regex.Pattern.quote(text), 1, 2));
      }
      public void insertUpdate(javax.swing.event.DocumentEvent e) { apply(); }
      public void removeUpdate(javax.swing.event.DocumentEvent e) { apply(); }
      public void changedUpdate(javax.swing.event.DocumentEvent e) { apply(); }
    });
    JPanel exchanges = new JPanel(new BorderLayout(4, 4));
    JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    tools.add(new JLabel("Filter"));
    tools.add(filter);
    tools.add(button("Import from Proxy history…", this::importHistory));
    tools.add(button("Import HAR…", this::importHar));
    tools.add(button("Delete selected", this::deleteSelected));
    JPanel more = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    more.add(button("Edit in IDE", this::editSelected));
    more.add(button("Snapshots…", this::showSnapshots));
    more.add(button("Compare with collection…", this::compareCollections));
    more.add(button("Export…", this::exportBundle));
    more.add(button("Import bundle…", this::importBundle));
    JPanel bars = new JPanel(new GridLayout(2, 1, 0, 2));
    bars.add(tools);
    bars.add(more);
    exchanges.add(bars, BorderLayout.NORTH);
    exchanges.add(new JScrollPane(table), BorderLayout.CENTER);

    JPanel miss = new JPanel(new BorderLayout(4, 4));
    JPanel missTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    missTools.add(new JLabel("Missing in Strict mode (this session)"));
    missTools.add(button("Clear", replayer::clearMissing));
    missTools.add(button("Copy URLs", this::copyMissing));
    miss.add(missTools, BorderLayout.NORTH);
    miss.add(new JScrollPane(new JList<>(missing)), BorderLayout.CENTER);

    JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, exchanges, miss);
    split.setResizeWeight(0.75);
    add(split, BorderLayout.CENTER);
    JPanel bottom = new JPanel(new BorderLayout());
    bottom.add(status, BorderLayout.CENTER);
    bottom.add(usage, BorderLayout.EAST);
    add(bottom, BorderLayout.SOUTH);

    refresh = new javax.swing.Timer(1000, e -> {
      poll();
      if (!edits.isEmpty() && applying.compareAndSet(false, true))
        work.background(this::applyEdits);
    });
    refresh.start();
    loadSettings();
    poll();
  }

  void close() {
    refresh.stop();
  }

  private static JButton button(String text, Runnable action) {
    JButton b = new JButton(text);
    b.addActionListener(e -> action.run());
    return b;
  }

  private ReplayStore store() {
    ReplayStore store = replayer.store();
    if (store == null) status.setText("Project storage unavailable; offline collections disabled");
    return store;
  }

  private void loadSettings() {
    loading = true;
    try {
      Replayer.Config c = replayer.config();
      mode.setSelectedItem(c.mode());
      collection.removeAllItems();
      ReplayStore store = replayer.store();
      List<String> names = store == null ? List.of() : store.collections();
      names.forEach(collection::addItem);
      if (!names.contains(c.collection())) collection.addItem(c.collection());
      collection.setSelectedItem(c.collection());
      proxy.setSelected(c.tools().contains(ToolType.PROXY.name()));
      repeater.setSelected(c.tools().contains(ToolType.REPEATER.name()));
      record.setSelected(c.recordMisses());
      ignored.setText(String.join(",", c.ignoredParams()));
    } finally {
      loading = false;
    }
  }

  private void save() {
    if (loading) return;
    Replayer.Config c = replayer.config();
    List<String> scope = new ArrayList<>();
    for (String tool : c.tools())
      if (!tool.equals("PROXY") && !tool.equals("REPEATER")) scope.add(tool);
    if (proxy.isSelected()) scope.add("PROXY");
    if (repeater.isSelected()) scope.add("REPEATER");
    String name = (String) collection.getSelectedItem();
    Replayer.Config next =
        c.with((Replay.Mode) mode.getSelectedItem(), name, scope, record.isSelected(),
            Arrays.asList(ignored.getText().split(",")));
    work.updateReplay(next, () -> {
      status.setText("Offline " + next.mode().name().toLowerCase(Locale.ROOT) + " · collection "
          + next.collection());
      seen = -1;
      poll();
    });
  }

  private void poll() {
    long version = replayer.version();
    if (version == seen) return;
    seen = version;
    ReplayStore store = replayer.store();
    String name = replayer.config().collection();
    model.rows = store == null || !store.collections().contains(name)
        ? List.of() : new ArrayList<>(store.exchanges(name));
    model.fireTableDataChanged();
    missing.clear();
    for (Replayer.Missing m : replayer.missing())
      missing.addElement(m.method() + " " + m.url() + (m.count() > 1 ? "  ×" + m.count() : ""));
    if (store != null)
      usage.setText(String.format("%d exchanges · %d served this session · %.1f of %d MiB used",
          model.rows.size(), model.rows.stream().filter(e -> replayer.served(e.id()) > 0).count(),
          store.usedBytes() / 1048576.0, store.quota() / 1048576));
  }

  private void changed(String message) {
    work.background(() -> {
      replayer.reindex();
      work.onEdt(() -> {
        loadSettings();
        status.setText(message);
        seen = -1;
        poll();
      });
    });
  }

  private String ask(String title, String initial) {
    String value = JOptionPane.showInputDialog(this, title, initial);
    return value == null || value.isBlank() ? null : value.trim();
  }

  private void newCollection() {
    ReplayStore store = store();
    String name = store == null ? null : ask("New collection name", "");
    if (name == null) return;
    work.background(() -> {
      try {
        store.create(name);
        work.onEdt(() -> {
          loadSettings();
          collection.setSelectedItem(name);
        });
      } catch (RuntimeException e) {
        work.onEdt(() -> status.setText("Not created: " + e.getMessage()));
      }
    });
  }

  private void renameCollection() {
    ReplayStore store = store();
    String from = (String) collection.getSelectedItem();
    String to = store == null || from == null ? null : ask("Rename collection " + from, from);
    if (to == null || to.equals(from)) return;
    work.background(() -> {
      try {
        store.rename(from, to);
        Replayer.Config c = replayer.config();
        work.onEdt(() -> {
          loadSettings();
          collection.setSelectedItem(to);
        });
      } catch (RuntimeException e) {
        work.onEdt(() -> status.setText("Not renamed: " + e.getMessage()));
      }
    });
  }

  private void deleteCollection() {
    ReplayStore store = store();
    String name = (String) collection.getSelectedItem();
    if (store == null || name == null) return;
    if (JOptionPane.showConfirmDialog(this, "Delete collection " + name + " and its "
            + store.count(name) + " recordings and snapshots? This cannot be undone.", "Delete collection",
            JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
    work.background(() -> {
      try {
        store.delete(name);
      } catch (RuntimeException e) {
        work.onEdt(() -> status.setText("Not deleted: " + e.getMessage()));
        return;
      }
      changed("Collection " + name + " deleted");
    });
  }

  private void deleteSelected() {
    ReplayStore store = store();
    int[] rows = table.getSelectedRows();
    if (store == null || rows.length == 0) return;
    List<String> ids = new ArrayList<>();
    for (int row : rows) ids.add(model.rows.get(table.convertRowIndexToModel(row)).id());
    String name = replayer.config().collection();
    work.background(() -> {
      autoSnapshot(store, name, "Before delete");
      store.remove(name, ids);
      changed(ids.size() + " recordings deleted");
    });
  }

  /** Adds traffic to the active collection off the EDT (traffic menu and history import). */
  void add(List<? extends HttpRequestResponse> items, String source) {
    ReplayStore store = store();
    if (store == null) return;
    String name = replayer.config().collection();
    work.background(() -> {
      int added = 0, skipped = 0;
      String error = null;
      if (!store.collections().contains(name)) store.create(name);
      autoSnapshot(store, name, "Before import");
      for (HttpRequestResponse item : items) {
        try {
          Replay.Draft draft = ReplayImport.fromTraffic(item, source);
          if (draft == null) skipped++;
          else {
            store.add(name, draft);
            added++;
          }
        } catch (Replay.QuotaExceeded e) {
          error = "storage full (" + e.getMessage() + ")";
          break;
        } catch (RuntimeException e) {
          skipped++;
        }
      }
      String message = "Added " + added + " to " + name + (skipped > 0 ? ", skipped " + skipped
          + " without a usable response" : "") + (error == null ? "" : "; stopped: " + error);
      changed(message);
    });
  }

  private void importHistory() {
    String contains = JOptionPane.showInputDialog(this,
        "Import Proxy history items whose host contains (empty = all):", "");
    if (contains == null) return;
    String needle = contains.trim().toLowerCase(Locale.ROOT);
    work.background(() -> {
      List<HttpRequestResponse> items = new ArrayList<>();
      for (var item : work.api.proxy().history()) {
        if (item.originalResponse() == null) continue;
        if (!needle.isEmpty()
            && !item.finalRequest().httpService().host().toLowerCase(Locale.ROOT).contains(needle))
          continue;
        items.add(HttpRequestResponse.httpRequestResponse(item.finalRequest(), item.originalResponse()));
      }
      work.onEdt(() -> {
        if (items.isEmpty()) {
          status.setText("No Proxy history items with a response match");
          return;
        }
        if (JOptionPane.showConfirmDialog(this, "Add " + items.size() + " items to collection "
                + replayer.config().collection() + "? Repeated URLs keep the newest response.",
                "Import from Proxy history", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
          add(items, "history");
      });
    });
  }

  private void importHar() {
    ReplayStore store = store();
    if (store == null) return;
    JFileChooser chooser = new JFileChooser();
    chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("HAR files", "har", "json"));
    if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
    java.nio.file.Path file = chooser.getSelectedFile().toPath();
    String name = replayer.config().collection();
    work.background(() -> {
      List<Replay.Draft> drafts;
      try (var reader = java.nio.file.Files.newBufferedReader(file, java.nio.charset.StandardCharsets.UTF_8)) {
        drafts = ReplayImport.fromHar(reader);
      } catch (Exception e) {
        work.onEdt(() -> status.setText("HAR not imported: " + e.getMessage()));
        return;
      }
      if (!store.collections().contains(name)) store.create(name);
      autoSnapshot(store, name, "Before HAR import");
      int added = 0;
      String error = null;
      for (Replay.Draft draft : drafts)
        try {
          store.add(name, draft);
          added++;
        } catch (Replay.QuotaExceeded e) {
          error = "storage full";
          break;
        } catch (RuntimeException e) {
          // Skip a single unusable entry.
        }
      changed("Imported " + added + " of " + drafts.size() + " HAR entries"
          + (error == null ? "" : "; stopped: " + error));
    });
  }

  /**
   * Strict mode plus hostname overrides to {@value PIN_IP}: Burp resolves DNS before extensions
   * run, so without them recorded hosts fail when there is no network (spike P0, A6).
   */
  private void goOffline() {
    ProjectStore project = work.store();
    if (store() == null || project == null) return;
    mode.setSelectedItem(Replay.Mode.STRICT); // saves via the listener
    work.background(() -> {
      Set<String> hosts = replayer.hosts();
      if (hosts.isEmpty()) {
        work.onEdt(() -> status.setText("Strict mode on; collection is empty, nothing to pin"));
        return;
      }
      var suite = work.api.burpSuite();
      String before = suite.exportProjectOptionsAsJson();
      String update = OfflineDns.add(before, hosts, PIN_IP);
      Set<String> pinned = new TreeSet<>(project.pinnedHosts());
      pinned.addAll(OfflineDns.added(before, update));
      suite.importProjectOptionsFromJson(update);
      project.setPinnedHosts(pinned);
      work.onEdt(() -> status.setText("Offline: Strict mode, " + hosts.size()
          + " hosts pinned to " + PIN_IP + " in Burp hostname overrides"));
    });
  }

  private void backOnline() {
    ProjectStore project = work.store();
    if (project == null) return;
    if (mode.getSelectedItem() == Replay.Mode.STRICT) mode.setSelectedItem(Replay.Mode.HYBRID);
    work.background(() -> {
      List<String> pinned = project.pinnedHosts();
      if (!pinned.isEmpty()) {
        var suite = work.api.burpSuite();
        suite.importProjectOptionsFromJson(
            OfflineDns.remove(suite.exportProjectOptionsAsJson(), pinned, PIN_IP));
        project.setPinnedHosts(List.of());
      }
      work.onEdt(() -> status.setText("Back online: Hybrid mode"
          + (pinned.isEmpty() ? "" : ", " + pinned.size() + " hostname overrides removed")));
    });
  }

  /** Undo point before an operation that replaces or deletes recordings (newest 10 kept). */
  private void autoSnapshot(ReplayStore store, String name, String label) {
    try {
      if (store.collections().contains(name) && store.count(name) > 0)
        store.snapshot(name, label, true);
    } catch (RuntimeException e) {
      work.diagnostics.message("Automatic snapshot failed (" + e.getClass().getSimpleName() + ")", true);
    }
  }

  private List<Replay.Exchange> selectedExchanges() {
    List<Replay.Exchange> list = new ArrayList<>();
    for (int row : table.getSelectedRows()) list.add(model.rows.get(table.convertRowIndexToModel(row)));
    return list;
  }

  /** Exports the decoded body; every save in the editor updates the recording. */
  private void editSelected() {
    ReplayStore store = store();
    List<Replay.Exchange> chosen = selectedExchanges();
    if (store == null || chosen.size() != 1) {
      status.setText("Select one recording to edit");
      return;
    }
    Replay.Exchange e = chosen.getFirst();
    String name = replayer.config().collection();
    work.background(() -> {
      try {
        byte[] raw = store.response(e.responseHash());
        if (raw == null) throw new java.io.IOException("recording data missing");
        java.nio.file.Path file = edits.open(name, e, raw);
        boolean opened = false;
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN))
          try {
            Desktop.getDesktop().open(file.toFile());
            opened = true;
          } catch (java.io.IOException | RuntimeException ignored) {
            // No associated application: the path is shown instead.
          }
        String where = file.toString();
        boolean shown = opened;
        work.onEdt(() -> status.setText((shown ? "Opened " : "Edit ") + where
            + " — every save updates the recording"));
      } catch (java.io.IOException | RuntimeException ex) {
        work.onEdt(() -> status.setText("Cannot edit: " + ex.getMessage()));
      }
    });
  }

  private void applyEdits() {
    try {
      ReplayStore store = replayer.store();
      List<ReplayEdits.Change> changes = edits.poll();
      if (store == null || changes.isEmpty()) return;
      int applied = 0;
      for (ReplayEdits.Change c : changes)
        try {
          edits.moved(c.file(), store.replaceResponse(c.collection(), c.exchangeId(), c.raw()).id());
          applied++;
        } catch (RuntimeException e) {
          work.diagnostics.message("Edit of " + c.file().getFileName() + " not applied: "
              + e.getMessage(), true);
        }
      if (applied > 0) changed("Applied " + applied + " edited file(s) to the recording");
    } finally {
      applying.set(false);
    }
  }

  private void showSnapshots() {
    ReplayStore store = store();
    String name = replayer.config().collection();
    if (store == null) return;
    if (!store.collections().contains(name)) {
      status.setText("Collection " + name + " is empty");
      return;
    }
    DefaultListModel<Replay.Snapshot> list = new DefaultListModel<>();
    JList<Replay.Snapshot> view = new JList<>(list);
    SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    view.setCellRenderer((l, snap, i, selected, focus) -> {
      JLabel label = new JLabel(time.format(new Date(snap.createdAt())) + "   " + snap.name()
          + (snap.auto() ? "  (auto)" : "") + "   " + snap.count() + " recordings");
      label.setOpaque(true);
      label.setBackground(selected ? l.getSelectionBackground() : l.getBackground());
      label.setForeground(selected ? l.getSelectionForeground() : l.getForeground());
      return label;
    });
    Runnable reload = () -> work.background(() -> {
      List<Replay.Snapshot> snaps = store.snapshots(name);
      work.onEdt(() -> {
        list.clear();
        snaps.forEach(list::addElement);
      });
    });
    JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this), "Snapshots of " + name);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    buttons.add(button("Take snapshot", () -> {
      String label = ask("Snapshot name", "v" + (list.size() + 1));
      if (label != null) work.background(() -> {
        try {
          store.snapshot(name, label, false);
        } catch (RuntimeException e) {
          work.onEdt(() -> status.setText("Snapshot failed: " + e.getMessage()));
        }
        reload.run();
      });
    }));
    buttons.add(button("Restore", () -> {
      Replay.Snapshot snap = view.getSelectedValue();
      if (snap == null) return;
      if (JOptionPane.showConfirmDialog(dialog, "Restore " + name + " to \"" + snap.name()
              + "\"? The current state is kept as an automatic snapshot.", "Restore",
              JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
      work.background(() -> {
        try {
          store.restore(name, snap.id());
          changed("Restored " + name + " to " + snap.name());
        } catch (RuntimeException e) {
          work.onEdt(() -> status.setText("Restore failed: " + e.getMessage()));
        }
        reload.run();
      });
    }));
    buttons.add(button("Compare with current", () -> {
      Replay.Snapshot snap = view.getSelectedValue();
      if (snap == null) return;
      work.background(() -> {
        var left = store.snapshotExchanges(snap.id());
        var right = store.exchanges(name);
        work.onEdt(() -> showDiff(snap.name(), name + " (current)", Replay.diff(left, right)));
      });
    }));
    buttons.add(button("Delete", () -> {
      Replay.Snapshot snap = view.getSelectedValue();
      if (snap != null) work.background(() -> {
        store.deleteSnapshot(snap.id());
        reload.run();
      });
    }));
    dialog.add(new JScrollPane(view), BorderLayout.CENTER);
    dialog.add(buttons, BorderLayout.SOUTH);
    dialog.setSize(620, 360);
    dialog.setLocationRelativeTo(this);
    reload.run();
    dialog.setVisible(true);
  }

  private void compareCollections() {
    ReplayStore store = store();
    if (store == null) return;
    String current = replayer.config().collection();
    Object[] others = store.collections().stream().filter(n -> !n.equals(current)).toArray();
    if (others.length == 0) {
      status.setText("Create or import a second collection to compare");
      return;
    }
    Object other = JOptionPane.showInputDialog(this, "Compare " + current + " with", "Compare",
        JOptionPane.PLAIN_MESSAGE, null, others, others[0]);
    if (other == null) return;
    work.background(() -> {
      var left = store.exchanges((String) other);
      var right = store.exchanges(current);
      work.onEdt(() -> showDiff((String) other, current, Replay.diff(left, right)));
    });
  }

  /** Differences table; double-click a changed row to open both responses in Burp Comparer. */
  private void showDiff(String leftName, String rightName, List<Replay.Change> changes) {
    String[] columns = {"Change", "Method", "URL", leftName, rightName};
    Object[][] rows = new Object[changes.size()][];
    for (int i = 0; i < rows.length; i++) {
      Replay.Change c = changes.get(i);
      Replay.Exchange any = c.left() != null ? c.left() : c.right();
      rows[i] = new Object[] {c.kind(), any.method(), any.url(),
          c.left() == null ? "" : c.left().status() + " · " + c.left().size() + " B",
          c.right() == null ? "" : c.right().status() + " · " + c.right().size() + " B"};
    }
    JTable diff = new JTable(rows, columns) {
      @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    diff.setAutoCreateRowSorter(true);
    diff.addMouseListener(new java.awt.event.MouseAdapter() {
      @Override public void mouseClicked(java.awt.event.MouseEvent e) {
        int row = diff.getSelectedRow();
        if (e.getClickCount() != 2 || row < 0) return;
        Replay.Change c = changes.get(diff.convertRowIndexToModel(row));
        ReplayStore store = replayer.store();
        if (c.left() == null || c.right() == null || store == null) return;
        work.background(() -> {
          byte[] a = store.response(c.left().responseHash()), b = store.response(c.right().responseHash());
          if (a != null && b != null)
            work.api.comparer().sendToComparer(
                burp.api.montoya.core.ByteArray.byteArray(Replayer.normalize(a)),
                burp.api.montoya.core.ByteArray.byteArray(Replayer.normalize(b)));
          work.onEdt(() -> status.setText("Sent both responses to Comparer"));
        });
      }
    });
    JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this),
        "Compare " + leftName + " → " + rightName + ": " + changes.size() + " differences");
    dialog.add(new JLabel(" Double-click a changed row to open both responses in Burp Comparer"),
        BorderLayout.NORTH);
    dialog.add(new JScrollPane(diff), BorderLayout.CENTER);
    dialog.setSize(900, 480);
    dialog.setLocationRelativeTo(this);
    dialog.setVisible(true);
  }

  private void exportBundle() {
    ReplayStore store = store();
    if (store == null) return;
    String name = replayer.config().collection();
    List<Replay.Exchange> chosen = selectedExchanges();
    JCheckBox redact = new JCheckBox("Remove Set-Cookie headers (recommended for sharing)", true);
    JFileChooser chooser = new JFileChooser();
    chooser.setSelectedFile(new java.io.File(name.replaceAll("[^A-Za-z0-9._-]", "_") + ".ctw.zip"));
    chooser.setAccessory(redact);
    if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
    java.nio.file.Path file = chooser.getSelectedFile().toPath();
    boolean strip = redact.isSelected();
    work.background(() -> {
      try {
        List<Replay.Exchange> list = chosen.isEmpty() ? store.exchanges(name) : chosen;
        int n = ReplayBundle.export(store, list, file, strip);
        work.onEdt(() -> status.setText("Exported " + n + " recordings to " + file));
      } catch (Exception e) {
        work.onEdt(() -> status.setText("Export failed: " + e.getMessage()));
      }
    });
  }

  private void importBundle() {
    ReplayStore store = store();
    if (store == null) return;
    JFileChooser chooser = new JFileChooser();
    chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("CTW bundles", "zip"));
    if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
    java.nio.file.Path file = chooser.getSelectedFile().toPath();
    String name = replayer.config().collection();
    work.background(() -> {
      try {
        autoSnapshot(store, name, "Before bundle import");
        int n = ReplayBundle.importInto(store, name, file);
        changed("Imported " + n + " recordings into " + name);
      } catch (Exception e) {
        work.onEdt(() -> status.setText("Import failed: " + e.getMessage()));
      }
    });
  }

  private void copyMissing() {
    StringBuilder text = new StringBuilder();
    for (Replayer.Missing m : replayer.missing()) text.append(m.url()).append('\n');
    Toolkit.getDefaultToolkit().getSystemClipboard()
        .setContents(new java.awt.datatransfer.StringSelection(text.toString()), null);
    status.setText("Copied " + replayer.missing().size() + " URLs");
  }

  private final class ExchangeModel extends AbstractTableModel {
    List<Replay.Exchange> rows = List.of();
    private final String[] columns =
        {"Method", "Host", "Path", "Status", "Type", "Size", "Source", "Recorded", "Served"};
    private final SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    @Override public int getRowCount() { return rows.size(); }
    @Override public int getColumnCount() { return columns.length; }
    @Override public String getColumnName(int c) { return columns[c]; }
    @Override public Class<?> getColumnClass(int c) {
      return c == 3 ? Integer.class : c == 5 || c == 8 ? Long.class : String.class;
    }

    @Override
    public Object getValueAt(int row, int column) {
      Replay.Exchange e = rows.get(row);
      return switch (column) {
        case 0 -> e.method();
        case 1 -> e.host() + (e.port() == Router.defaultPort(e.scheme()) ? "" : ":" + e.port());
        case 2 -> e.path();
        case 3 -> e.status();
        case 4 -> e.contentType();
        case 5 -> e.size();
        case 6 -> e.source();
        case 7 -> time.format(new Date(e.recordedAt()));
        default -> replayer.served(e.id());
      };
    }
  }
}
