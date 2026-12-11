package changetheworld;

import burp.api.montoya.core.Registration;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.swing.*;

/** Top bar: workspace switcher, module status and library export/import; plus a Burp menu. EDT. */
final class WorkspaceBar extends JPanel {
  private static final String NONE = "(no workspace)";
  private final Workspace work;
  private final JComboBox<String> choice = new JComboBox<>();
  private final JLabel state = new JLabel(" "), message = new JLabel(" ");
  private final javax.swing.Timer refresh;
  private Registration menu;
  private boolean loading;

  WorkspaceBar(Workspace work) {
    super(new BorderLayout(8, 0));
    this.work = work;
    setBorder(BorderFactory.createEmptyBorder(6, 8, 0, 8));
    JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    left.add(new JLabel("Workspace"));
    left.add(choice);
    left.add(button("Save as…", this::saveAs));
    left.add(button("Update", this::update));
    left.add(button("Delete", this::delete));
    left.add(button("Export library…", this::exportLibrary));
    left.add(button("Import library…", this::importLibrary));
    choice.setToolTipText("Switch mock, router and offline settings in one step");
    choice.addActionListener(e -> {
      if (!loading) switchTo((String) choice.getSelectedItem());
    });
    add(left, BorderLayout.WEST);
    add(message, BorderLayout.CENTER);
    add(state, BorderLayout.EAST);
    refresh = new javax.swing.Timer(1000, e -> showState());
    refresh.start();
    reload();
  }

  void close() {
    refresh.stop();
    if (menu != null) menu.deregister();
  }

  private static JButton button(String text, Runnable action) {
    JButton b = new JButton(text);
    b.addActionListener(e -> action.run());
    return b;
  }

  private void showState() {
    Router.Config r = work.router.config();
    Replayer.Config o = work.replayer.config();
    state.setText(Profiles.status(work.engine.configuration().enabled(), r.enabled(), r.active(),
        r.tools(), o.mode(), o.collection()));
  }

  /** Rebuilds the combo box and the Burp menu from the saved workspaces. */
  private void reload() {
    Profiles.Library library = work.profiles();
    loading = true;
    try {
      choice.removeAllItems();
      choice.addItem(NONE);
      library.profiles().forEach(p -> choice.addItem(p.name()));
      choice.setSelectedItem(library.active().isEmpty() ? NONE : library.active());
    } finally {
      loading = false;
    }
    if (menu != null) menu.deregister();
    menu = null;
    JMenu burpMenu = new JMenu("ChangeTheWorld");
    ButtonGroup group = new ButtonGroup();
    for (Profiles.Profile p : library.profiles()) {
      JRadioButtonMenuItem item = new JRadioButtonMenuItem(p.name(), p.name().equals(library.active()));
      item.setToolTipText(p.summary());
      item.addActionListener(e -> choice.setSelectedItem(p.name()));
      group.add(item);
      burpMenu.add(item);
    }
    if (library.profiles().isEmpty()) {
      JMenuItem hint = new JMenuItem("Save a workspace in the ChangeTheWorld tab");
      hint.setEnabled(false);
      burpMenu.add(hint);
    }
    try {
      menu = work.api.userInterface().menuBar().registerMenu(burpMenu);
    } catch (RuntimeException e) {
      // The tab works without the menu (e.g. headless tests).
    }
    showState();
  }

  private void switchTo(String name) {
    if (name == null || name.equals(NONE)) return;
    work.profiles().find(name).ifPresent(p -> work.activate(p, () -> {
      reload();
      message.setText("Switched to " + name + " — " + p.summary());
    }));
  }

  private Profiles.Profile current(String name) {
    return Profiles.Profile.capture(name, work.engine.configuration(), work.router.config(),
        work.replayer.config());
  }

  private void saveAs() {
    String name = JOptionPane.showInputDialog(this,
        "Workspace name (saves the current mock, router and offline settings)", "");
    if (name == null || name.isBlank()) return;
    try {
      Profiles.Profile p = current(name.trim());
      if (work.profiles().find(p.name()).isPresent()
          && JOptionPane.showConfirmDialog(this, "Replace workspace " + p.name() + "?",
              "Workspace", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
      work.saveProfiles(work.profiles().with(p));
      reload();
    } catch (IllegalArgumentException e) {
      message.setText(e.getMessage());
    }
  }

  private void update() {
    String name = (String) choice.getSelectedItem();
    if (name == null || name.equals(NONE)) {
      saveAs();
      return;
    }
    work.saveProfiles(work.profiles().with(current(name)));
    reload();
    message.setText("Workspace " + name + " updated from current settings");
  }

  private void delete() {
    String name = (String) choice.getSelectedItem();
    if (name == null || name.equals(NONE)) return;
    // Only the combination is removed; rules, routes and recordings stay.
    work.saveProfiles(work.profiles().without(name));
    reload();
    message.setText("Workspace " + name + " deleted (settings unchanged)");
  }

  private void exportLibrary() {
    JFileChooser chooser = new JFileChooser();
    chooser.setSelectedFile(new java.io.File("changetheworld-library.json"));
    if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
    Path file = chooser.getSelectedFile().toPath();
    var export = new Profiles.Export(work.engine.configuration(), work.router.config(),
        work.profiles());
    work.background(() -> {
      try {
        Files.writeString(file, Profiles.exportJson(export), StandardCharsets.UTF_8);
        work.onEdt(() -> message.setText("Library exported to " + file));
      } catch (Exception e) {
        work.onEdt(() -> message.setText("Export failed: " + e.getMessage()));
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
        work.onEdt(() -> message.setText("Import failed: " + e.getMessage()));
        return;
      }
      work.onEdt(() -> {
        if (JOptionPane.showConfirmDialog(this, "Replace mock rules (" + library.mock().rules().size()
                + "), router profiles (" + library.router().profiles().size() + ") and workspaces ("
                + library.workspaces().profiles().size() + ")? Offline recordings are kept.",
                "Import library", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        work.importLibrary(library, () -> {
          reload();
          message.setText("Library imported from " + file.getFileName());
        });
      });
    });
  }
}
