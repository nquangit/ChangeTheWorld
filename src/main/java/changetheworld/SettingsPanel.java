package changetheworld;

import changetheworld.ui.StyledButton;
import changetheworld.ui.Toast;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.swing.*;

/** Last tab: library import/export, legacy mock JSON, storage, diagnostics and offline DNS. EDT. */
final class SettingsPanel extends JPanel {
  private final Workspace work;
  private final MainPanel mock;
  private final Runnable libraryChanged;
  private final JLabel storage = new JLabel(" "), dns = new JLabel(" ");
  private final JCheckBox debug = new JCheckBox("Debug diagnostics (log every activation and match)");

  SettingsPanel(Workspace work, MainPanel mock, Runnable libraryChanged) {
    super(new BorderLayout());
    this.work = work;
    this.mock = mock;
    this.libraryChanged = libraryChanged;
    JPanel stack = new JPanel();
    stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
    stack.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

    JButton exportLibrary = StyledButton.primary("Export library…");
    exportLibrary.addActionListener(e -> exportLibrary());
    stack.add(card("Library",
        "Mock rules, router profiles and workspaces in one JSON file, to reuse in another project."
            + " Offline recordings travel separately as bundles from the Offline tab.",
        exportLibrary, button("Import library…", this::importLibrary),
        button("Import mock rules JSON…", mock::importRules),
        button("Export mock rules JSON…", mock::exportRules)));
    stack.add(card("Storage", "Offline recordings are stored in this Burp project. Old automatic"
        + " snapshots are cleaned up on their own (newest 10 kept).", storage));
    debug.addActionListener(e -> mock.setDebug(debug.isSelected()));
    stack.add(card("Diagnostics", "Hit counts and recent decisions are in the Mock tab's Activity"
        + " view and in the extension output.", debug));
    stack.add(card("Offline DNS", "Go offline pins recorded hosts to 127.0.0.1 in Burp's hostname"
        + " resolution overrides; Back online removes only the entries ChangeTheWorld added.", dns));
    stack.add(Box.createVerticalGlue());
    add(new JScrollPane(stack), BorderLayout.CENTER);
    refresh();
  }

  private static JButton button(String text, Runnable action) {
    JButton b = new JButton(text);
    b.addActionListener(e -> action.run());
    return b;
  }

  private static JPanel card(String title, String text, JComponent... controls) {
    JPanel card = new JPanel(new BorderLayout(0, 6)) {
      @Override public Dimension getMaximumSize() { // grow sideways only, as tall as the wrapped text
        return new Dimension(Math.max(getPreferredSize().width, 900), getPreferredSize().height);
      }
    };
    card.setAlignmentX(LEFT_ALIGNMENT);
    card.setBorder(BorderFactory.createCompoundBorder(
        BorderFactory.createTitledBorder(title), BorderFactory.createEmptyBorder(4, 8, 8, 8)));
    // Plain wrapped text: Burp disables HTML rendering in extension labels.
    JTextArea hint = new JTextArea(text);
    hint.setEditable(false);
    hint.setFocusable(false);
    hint.setOpaque(false);
    hint.setLineWrap(true);
    hint.setWrapStyleWord(true);
    hint.setBorder(null);
    hint.setFont(UIManager.getFont("Label.font"));
    hint.setForeground(UIManager.getColor("Label.disabledForeground"));
    card.add(hint, BorderLayout.NORTH);
    JPanel row = new JPanel(new changetheworld.ui.WrapLayout(FlowLayout.LEFT, 6, 2));
    for (JComponent c : controls) row.add(c);
    card.add(row, BorderLayout.CENTER);
    return card;
  }

  /** Called when the tab is shown: reads storage numbers off the EDT. */
  void refresh() {
    debug.setSelected(mock.debugEnabled());
    work.background(() -> {
      ReplayStore store = work.replayer.store();
      ProjectStore project = work.store();
      String usage = store == null ? "Project storage unavailable"
          : String.format("Offline: %.1f of %d MiB used · %d collection(s)",
              store.usedBytes() / 1048576.0, store.quota() / 1048576, store.collections().size());
      int pinned = project == null ? 0 : project.pinnedHosts().size();
      work.onEdt(() -> {
        storage.setText(usage);
        dns.setText(pinned == 0 ? "No hosts pinned." : pinned + " host(s) currently pinned.");
      });
    });
  }

  private void exportLibrary() {
    JFileChooser chooser = new JFileChooser();
    chooser.setSelectedFile(new java.io.File("changetheworld-library.json"));
    if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
    Path file = chooser.getSelectedFile().toPath();
    var export = new Profiles.Export(work.engine.configuration(), work.router.config(), work.profiles());
    work.background(() -> {
      try {
        Files.writeString(file, Profiles.exportJson(export), StandardCharsets.UTF_8);
        work.onEdt(() -> Toast.show(this, "Library exported to " + file.getFileName()));
      } catch (Exception e) {
        work.onEdt(() -> Toast.show(this, "Export failed: " + e.getMessage()));
      }
    });
  }

  private void importLibrary() {
    JFileChooser chooser = new JFileChooser();
    if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
    Path file = chooser.getSelectedFile().toPath();
    work.background(() -> {
      Profiles.Export library;
      try {
        library = Profiles.importJson(new String(
            Content.readFile(file, Profiles.MAX_JSON), StandardCharsets.UTF_8));
      } catch (Exception e) {
        work.onEdt(() -> Toast.show(this, "Import failed: " + e.getMessage()));
        return;
      }
      work.onEdt(() -> {
        if (JOptionPane.showConfirmDialog(this, "Replace mock rules (" + library.mock().rules().size()
                + "), router profiles (" + library.router().profiles().size() + ") and workspaces ("
                + library.workspaces().profiles().size() + ")? Offline recordings are kept.",
                "Import library", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        work.importLibrary(library, () -> {
          libraryChanged.run();
          Toast.show(this, "Library imported from " + file.getFileName());
        });
      });
    });
  }
}
