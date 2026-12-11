package changetheworld;

import burp.api.montoya.core.ToolType;
import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/** Router tab: profiles, tool scope, ordered routes and a URL tester. EDT only. */
final class RouterPanel extends JPanel {
  static final List<ToolType> TOOLS =
      List.of(
          ToolType.PROXY, ToolType.REPEATER, ToolType.INTRUDER, ToolType.SCANNER,
          ToolType.EXTENSIONS, ToolType.TARGET);

  private final Workspace work;
  private final JCheckBox enabled = new JCheckBox("Router on");
  private final JComboBox<String> profile = new JComboBox<>();
  private final Map<ToolType, JCheckBox> tools = new EnumMap<>(ToolType.class);
  private final RouteModel model = new RouteModel();
  private final JTable table = new JTable(model);
  private final JTextField name = new JTextField(), host = new JTextField(), path = new JTextField(),
      ports = new JTextField(), methods = new JTextField(), targetHost = new JTextField(),
      targetPort = new JTextField(), pathFrom = new JTextField(), pathTo = new JTextField(),
      testUrl = new JTextField();
  private final JComboBox<Rule.HostMode> hostMode = new JComboBox<>(Rule.HostMode.values());
  private final JComboBox<Rule.PathMode> pathMode = new JComboBox<>(Rule.PathMode.values());
  private final JComboBox<String> protocol = new JComboBox<>(new String[] {"any", "http", "https"});
  private final JComboBox<String> scheme = new JComboBox<>(new String[] {"keep", "http", "https"});
  private final JComboBox<Route.HostHeader> hostHeader =
      new JComboBox<>(Route.HostHeader.values());
  private final JCheckBox stripAuth = new JCheckBox("Strip Authorization and Cookie");
  private final JCheckBox rewrite = new JCheckBox("Rewrite Location and Set-Cookie back", true);
  private final JCheckBox inScope = new JCheckBox("Only in Target scope");
  private final JLabel status = new JLabel(" "), testResult = new JLabel(" ");
  private boolean loading;

  RouterPanel(Workspace work) {
    super(new BorderLayout(8, 8));
    this.work = work;
    setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

    JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    top.add(enabled);
    top.add(new JLabel("  Profile"));
    top.add(profile);
    top.add(button("New", this::newProfile));
    top.add(button("Rename", this::renameProfile));
    top.add(button("Delete", this::deleteProfile));
    top.add(new JLabel("  Tools"));
    for (ToolType tool : TOOLS) {
      JCheckBox box = new JCheckBox(tool.toolName());
      box.addActionListener(e -> saveSettings());
      tools.put(tool, box);
      top.add(box);
    }
    enabled.addActionListener(e -> saveSettings());
    profile.addActionListener(
        e -> {
          if (!loading) saveSettings();
        });
    add(top, BorderLayout.NORTH);

    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.getColumnModel().getColumn(0).setMaxWidth(40);
    table.getSelectionModel().addListSelectionListener(e -> {
      if (!e.getValueIsAdjusting()) show(selected());
    });
    JPanel list = new JPanel(new BorderLayout(4, 4));
    list.add(new JScrollPane(table), BorderLayout.CENTER);
    JPanel order = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    order.add(button("New route", this::newRoute));
    order.add(button("Delete", this::deleteRoute));
    order.add(button("Up", () -> move(-1)));
    order.add(button("Down", () -> move(1)));
    list.add(order, BorderLayout.SOUTH);

    JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, list, new JScrollPane(form()));
    split.setResizeWeight(0.45);
    add(split, BorderLayout.CENTER);

    JPanel bottom = new JPanel(new BorderLayout(6, 4));
    JPanel test = new JPanel(new BorderLayout(6, 0));
    test.add(new JLabel("Test URL"), BorderLayout.WEST);
    test.add(testUrl, BorderLayout.CENTER);
    test.add(button("Test", this::test), BorderLayout.EAST);
    testUrl.addActionListener(e -> test());
    bottom.add(test, BorderLayout.NORTH);
    bottom.add(testResult, BorderLayout.CENTER);
    bottom.add(status, BorderLayout.SOUTH);
    add(bottom, BorderLayout.SOUTH);

    load(work.router.config());
    show(null);
  }

  private JPanel form() {
    JPanel form = new JPanel(new GridBagLayout());
    GridBagConstraints c = new GridBagConstraints();
    c.insets = new Insets(2, 4, 2, 4);
    c.fill = GridBagConstraints.HORIZONTAL;
    int[] row = {0};
    addRow(form, c, row, "Name", name);
    addRow(form, c, row, "Match host", pair(host, hostMode));
    addRow(form, c, row, "Match path", pair(path, pathMode));
    addRow(form, c, row, "Protocol", protocol);
    addRow(form, c, row, "Ports", ports);
    addRow(form, c, row, "Methods", methods);
    addRow(form, c, row, "", inScope);
    addRow(form, c, row, "Target scheme", scheme);
    addRow(form, c, row, "Target host", targetHost);
    addRow(form, c, row, "Target port", targetPort);
    addRow(form, c, row, "Replace path prefix", pathFrom);
    addRow(form, c, row, "with", pathTo);
    addRow(form, c, row, "Host header", hostHeader);
    addRow(form, c, row, "", stripAuth);
    addRow(form, c, row, "", rewrite);
    targetHost.setToolTipText("Empty keeps the original host");
    targetPort.setToolTipText("Empty or 0 keeps the port (switching scheme maps 80/443)");
    pathTo.setToolTipText("Empty removes the prefix");
    stripAuth.setToolTipText("Avoid sending one environment's credentials to another");
    JPanel save = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    save.add(button("Save route", this::saveRoute));
    c.gridx = 1;
    c.gridy = row[0]++;
    form.add(save, c);
    c.gridy = row[0];
    c.weighty = 1;
    form.add(Box.createGlue(), c);
    return form;
  }

  private static JPanel pair(JComponent field, JComponent mode) {
    JPanel p = new JPanel(new BorderLayout(4, 0));
    p.add(field, BorderLayout.CENTER);
    p.add(mode, BorderLayout.EAST);
    return p;
  }

  private static void addRow(JPanel form, GridBagConstraints c, int[] row, String label,
      JComponent field) {
    c.gridy = row[0]++;
    c.gridx = 0;
    c.weightx = 0;
    form.add(new JLabel(label), c);
    c.gridx = 1;
    c.weightx = 1;
    form.add(field, c);
  }

  private static JButton button(String text, Runnable action) {
    JButton b = new JButton(text);
    b.addActionListener(e -> action.run());
    return b;
  }

  /** Shows the router's active configuration after an outside change. EDT. */
  void reload() {
    load(work.router.config());
  }

  private void load(Router.Config config) {
    loading = true;
    try {
      enabled.setSelected(config.enabled());
      profile.removeAllItems();
      config.profiles().keySet().forEach(profile::addItem);
      profile.setSelectedItem(config.active());
      tools.forEach((tool, box) -> box.setSelected(config.tools().contains(tool.name())));
      int selected = table.getSelectedRow();
      model.routes = new ArrayList<>(config.routes());
      model.fireTableDataChanged();
      if (selected >= 0 && selected < model.routes.size())
        table.setRowSelectionInterval(selected, selected);
    } finally {
      loading = false;
    }
  }

  private boolean activate(Router.Config config, String message) {
    try {
      work.updateRouter(config);
      load(config);
      status.setText(message);
      return true;
    } catch (RuntimeException | StackOverflowError e) {
      status.setText("Not saved: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
      return false;
    }
  }

  private void saveSettings() {
    if (loading) return;
    Router.Config current = work.router.config();
    List<String> scope = new ArrayList<>();
    // Keep tools this tab does not list (set by import) instead of silently dropping them.
    for (String tool : current.tools())
      if (TOOLS.stream().noneMatch(t -> t.name().equals(tool))) scope.add(tool);
    tools.forEach((tool, box) -> {
      if (box.isSelected()) scope.add(tool.name());
    });
    String active = (String) profile.getSelectedItem();
    activate(current.with(enabled.isSelected(), active, current.profiles(), scope),
        enabled.isSelected() ? "Router on: profile " + active : "Router off");
  }

  private String ask(String title, String initial) {
    String value = JOptionPane.showInputDialog(this, title, initial);
    return value == null || value.isBlank() ? null : value.trim();
  }

  private void newProfile() {
    String n = ask("New profile name (copies the current routes)", "");
    if (n == null) return;
    Router.Config c = work.router.config();
    if (c.profiles().containsKey(n)) {
      status.setText("Profile " + n + " already exists");
      return;
    }
    List<Route> copy = c.routes().stream().map(r -> copyOf(r, r.name())).toList();
    Router.Config next = c.withRoutes(n, copy);
    activate(next.with(next.enabled(), n, next.profiles(), next.tools()), "Profile " + n + " created");
  }

  private void renameProfile() {
    Router.Config c = work.router.config();
    String n = ask("Rename profile " + c.active(), c.active());
    if (n == null || n.equals(c.active())) return;
    if (c.profiles().containsKey(n)) {
      status.setText("Profile " + n + " already exists");
      return;
    }
    Map<String, List<Route>> next = new LinkedHashMap<>();
    c.profiles().forEach((k, v) -> next.put(k.equals(c.active()) ? n : k, v));
    activate(c.with(c.enabled(), n, next, c.tools()), "Profile renamed to " + n);
  }

  private void deleteProfile() {
    Router.Config c = work.router.config();
    if (c.profiles().size() == 1) {
      status.setText("The last profile cannot be deleted; delete its routes instead");
      return;
    }
    if (JOptionPane.showConfirmDialog(this, "Delete profile " + c.active() + " and its "
        + c.routes().size() + " routes?", "Delete profile", JOptionPane.OK_CANCEL_OPTION)
        != JOptionPane.OK_OPTION) return;
    Map<String, List<Route>> next = new LinkedHashMap<>(c.profiles());
    next.remove(c.active());
    activate(c.with(c.enabled(), null, next, c.tools()), "Profile deleted");
  }

  private Route selected() {
    int row = table.getSelectedRow();
    return row < 0 ? null : model.routes.get(row);
  }

  private void show(Route r) {
    boolean has = r != null;
    name.setText(has ? r.name() : "");
    host.setText(has ? r.host() : "");
    hostMode.setSelectedItem(has ? r.hostMode() : Rule.HostMode.EXACT);
    path.setText(has ? r.path() : "/");
    pathMode.setSelectedItem(has ? r.pathMode() : Rule.PathMode.PREFIX);
    protocol.setSelectedItem(has ? r.protocol() : "any");
    ports.setText(has ? r.ports() : "*");
    methods.setText(has ? r.methods() : "*");
    inScope.setSelected(has && r.inScopeOnly());
    scheme.setSelectedItem(has && !r.targetScheme().isEmpty() ? r.targetScheme() : "keep");
    targetHost.setText(has ? r.targetHost() : "");
    targetPort.setText(has && r.targetPort() > 0 ? Integer.toString(r.targetPort()) : "");
    pathFrom.setText(has ? r.pathFrom() : "");
    pathTo.setText(has ? r.pathTo() : "");
    hostHeader.setSelectedItem(has ? r.hostHeader() : Route.HostHeader.TARGET);
    stripAuth.setSelected(has && r.stripAuth());
    rewrite.setSelected(!has || r.rewriteResponse());
  }

  private Route fromForm(Route base) {
    int port;
    try {
      String p = targetPort.getText().trim();
      port = p.isEmpty() ? 0 : Integer.parseInt(p);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Target port must be a number");
    }
    String s = (String) scheme.getSelectedItem();
    return new Route(
        base == null ? UUID.randomUUID() : base.id(),
        base == null || base.enabled(),
        name.getText(), (String) protocol.getSelectedItem(), host.getText(),
        (Rule.HostMode) hostMode.getSelectedItem(), ports.getText(), methods.getText(),
        path.getText(), (Rule.PathMode) pathMode.getSelectedItem(),
        base == null ? List.of() : base.conditions(), inScope.isSelected(),
        "keep".equals(s) ? "" : s, targetHost.getText(), port, pathFrom.getText(),
        pathTo.getText(), (Route.HostHeader) hostHeader.getSelectedItem(), stripAuth.isSelected(),
        rewrite.isSelected());
  }

  private void newRoute() {
    table.clearSelection();
    show(null);
    name.setText("Route " + (model.routes.size() + 1));
    host.requestFocusInWindow();
    status.setText("Fill in the form, then Save route");
  }

  private void saveRoute() {
    Route base = selected();
    Route route;
    try {
      route = fromForm(base);
    } catch (RuntimeException | StackOverflowError e) {
      status.setText("Not saved: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
      return;
    }
    List<Route> next = new ArrayList<>(model.routes);
    int index = base == null ? next.size() : next.indexOf(base);
    if (base == null) next.add(route);
    else next.set(index, route);
    Router.Config c = work.router.config();
    if (activate(c.withRoutes(c.active(), next), "Route " + route.name() + " saved"))
      table.setRowSelectionInterval(index, index);
  }

  private void deleteRoute() {
    Route r = selected();
    if (r == null) return;
    List<Route> next = new ArrayList<>(model.routes);
    next.remove(r);
    Router.Config c = work.router.config();
    activate(c.withRoutes(c.active(), next), "Route " + r.name() + " deleted");
    show(null);
  }

  private void move(int delta) {
    int row = table.getSelectedRow(), to = row + delta;
    if (row < 0 || to < 0 || to >= model.routes.size()) return;
    List<Route> next = new ArrayList<>(model.routes);
    Collections.swap(next, row, to);
    Router.Config c = work.router.config();
    if (activate(c.withRoutes(c.active(), next), "Order saved; first match wins"))
      table.setRowSelectionInterval(to, to);
  }

  private void test() {
    try {
      testResult.setText(work.router.explain(testUrl.getText()));
    } catch (RuntimeException e) {
      testResult.setText(e.getMessage());
    }
  }

  private static Route copyOf(Route r, String newName) {
    return new Route(UUID.randomUUID(), r.enabled(), newName, r.protocol(), r.host(), r.hostMode(),
        r.ports(), r.methods(), r.path(), r.pathMode(), r.conditions(), r.inScopeOnly(),
        r.targetScheme(), r.targetHost(), r.targetPort(), r.pathFrom(), r.pathTo(),
        r.hostHeader(), r.stripAuth(), r.rewriteResponse());
  }

  /** Adds a route from the traffic menu to the active profile and selects it. */
  void addRoute(Route route) {
    Router.Config c = work.router.config();
    List<Route> next = new ArrayList<>(c.routes());
    next.add(route);
    if (activate(c.withRoutes(c.active(), next), "Route " + route.name() + " added"))
      table.setRowSelectionInterval(next.size() - 1, next.size() - 1);
  }

  private final class RouteModel extends AbstractTableModel {
    List<Route> routes = new ArrayList<>();
    private final String[] columns = {"On", "Name", "Match", "Target"};

    @Override public int getRowCount() { return routes.size(); }
    @Override public int getColumnCount() { return columns.length; }
    @Override public String getColumnName(int column) { return columns[column]; }
    @Override public Class<?> getColumnClass(int column) {
      return column == 0 ? Boolean.class : String.class;
    }
    @Override public boolean isCellEditable(int row, int column) { return column == 0; }

    @Override
    public Object getValueAt(int row, int column) {
      Route r = routes.get(row);
      return switch (column) {
        case 0 -> r.enabled();
        case 1 -> r.name();
        case 2 -> r.host() + (r.path().equals("/") && r.pathMode() == Rule.PathMode.PREFIX ? "" : " " + r.path());
        default -> r.targetSummary();
      };
    }

    @Override
    public void setValueAt(Object value, int row, int column) {
      List<Route> next = new ArrayList<>(routes);
      next.set(row, routes.get(row).withEnabled(Boolean.TRUE.equals(value)));
      Router.Config c = work.router.config();
      activate(c.withRoutes(c.active(), next), "Route " + next.get(row).name()
          + (Boolean.TRUE.equals(value) ? " on" : " off"));
    }
  }
}
