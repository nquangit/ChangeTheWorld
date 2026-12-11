package changetheworld.ui;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.text.JTextComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.IntPredicate;

/**
 * Row-level actions for tables and lists, replacing Add/Edit/Remove button bars:
 * right-click opens a context menu (rows are selected first), double-click or Enter runs Edit,
 * Delete runs Remove, Ctrl+C / Ctrl+Shift+C run the copy actions. Right-clicking empty space still offers actions that need no selection.
 * Menu items are ordered and colored by {@link MenuGroup}; separators fall between groups.
 *
 * <pre>RowActions.on(table).add("Add provider", this::add).edit(this::edit).remove(this::remove).install();</pre>
 */
public final class RowActions {
    private record Item(String label, Runnable action, boolean needsSelection, boolean needsRows, KeyStroke accelerator, MenuGroup group) {
        Item(String label, Runnable action, boolean needsSelection, MenuGroup group) { this(label, action, needsSelection, false, null, group); }
        Item withGroup(MenuGroup value) { return new Item(label, action, needsSelection, needsRows, accelerator, value); }
    }

    /** Text to put on the clipboard for one row, and the feedback shown after copying it. */
    public record Copied(String text, String feedback) {
    }

    private final JComponent target;
    private final Function<Point, Integer> rowAt;
    private final IntPredicate isSelected;
    private final IntConsumer select;
    private final BooleanSupplier hasSelection;
    private final IntSupplier rowCount;
    private final Supplier<int[]> selectedModelRows;
    private final List<Item> items = new ArrayList<>();
    private Runnable edit;
    private Runnable remove;
    private Runnable copy;
    private Runnable copyValue;
    private Consumer<String> clipboard = RowActions::systemClipboard;
    private String lastCopyFeedback = "";

    private RowActions(JComponent target, Function<Point, Integer> rowAt, IntPredicate isSelected,
                       IntConsumer select, BooleanSupplier hasSelection, IntSupplier rowCount,
                       Supplier<int[]> selectedModelRows) {
        this.target = target;
        this.rowAt = rowAt;
        this.isSelected = isSelected;
        this.select = select;
        this.hasSelection = hasSelection;
        this.rowCount = rowCount;
        this.selectedModelRows = selectedModelRows;
    }

    /** Starts actions for a table; the table is made to fill its viewport so empty space is clickable. */
    public static RowActions on(JTable table) {
        table.setFillsViewportHeight(true);
        return new RowActions(table, table::rowAtPoint, table::isRowSelected,
                row -> table.setRowSelectionInterval(row, row), () -> table.getSelectedRow() >= 0, table::getRowCount,
                () -> Arrays.stream(table.getSelectedRows()).map(table::convertRowIndexToModel).toArray());
    }

    /** Starts actions for a list. */
    public static RowActions on(JList<?> list) {
        return new RowActions(list, point -> {
            int row = list.locationToIndex(point);
            return row >= 0 && list.getCellBounds(row, row).contains(point) ? row : -1;
        }, list::isSelectedIndex, list::setSelectedIndex, () -> list.getSelectedIndex() >= 0, () -> list.getModel().getSize(),
                list::getSelectedIndices);
    }

    /** Adds an action that needs no selection (for example "Add provider"); group {@link MenuGroup#CREATE}. */
    public RowActions add(String label, Runnable action) {
        items.add(new Item(label, action, false, MenuGroup.CREATE));
        return this;
    }

    /**
     * Adds an action that needs no selection and is also bound to {@code key} while the component has focus, so it
     * works on an empty table (for example "Paste rules").
     */
    public RowActions add(String label, KeyStroke key, Runnable action) {
        Item item = new Item(label, action, false, false, java.util.Objects.requireNonNull(key, "key"), MenuGroup.CREATE);
        items.add(item); keyed.add(item);
        return this;
    }

    /** Puts the item added last into {@code group}, which decides its color and position in the menu. */
    public RowActions group(MenuGroup group) {
        items.set(items.size() - 1, items.getLast().withGroup(java.util.Objects.requireNonNull(group, "group")));
        return this;
    }

    /** Adds "Edit"; also bound to double-click and Enter. */
    public RowActions edit(Runnable action) {
        return edit("Edit", action);
    }

    /** Adds a labelled edit action; also bound to double-click and Enter. */
    public RowActions edit(String label, Runnable action) {
        edit = action;
        items.add(new Item(label, action, true, MenuGroup.EDIT));
        return this;
    }

    /**
     * Adds an action that applies to the selected row(s); group {@link MenuGroup#EDIT}, or {@link MenuGroup#CREATE}
     * for labels starting with "Duplicate". Use {@link #group} for anything else.
     */
    public RowActions item(String label, Runnable action) {
        items.add(new Item(label, action, true, defaultGroup(label)));
        return this;
    }

    /** Adds a selected-row action that is also bound to {@code key} (shown as the menu item's accelerator). */
    public RowActions item(String label, KeyStroke key, Runnable action) {
        Item item = new Item(label, action, true, false, java.util.Objects.requireNonNull(key, "key"), defaultGroup(label));
        items.add(item); keyed.add(item);
        return this;
    }
    private final List<Item> keyed = new ArrayList<>();

    private static MenuGroup defaultGroup(String label) {
        return label.startsWith("Duplicate") ? MenuGroup.CREATE : MenuGroup.EDIT;
    }

    /** Adds "Remove"; also bound to the Delete key. */
    public RowActions remove(Runnable action) {
        return remove("Remove", action);
    }

    /** Adds a labelled remove action; also bound to the Delete key. */
    public RowActions remove(String label, Runnable action) {
        remove = action;
        items.add(new Item(label, action, true, MenuGroup.DELETE));
        return this;
    }

    /**
     * Adds a copy action bound to Ctrl+C (Cmd+C on macOS), replacing the component's default copy of raw cells
     * (and cut, which would export the same cells). {@code text} maps a selected model row to its text, typically
     * a {@code {{placeholder}}}; rows mapping to null or blank are skipped and multiple rows are joined by lines.
     */
    public RowActions copy(String label, IntFunction<String> text) {
        return copyReported(label, false, row -> new Copied(text.apply(row), null));
    }

    /**
     * Adds a second copy action bound to Ctrl+Shift+C (Cmd+Shift+C), usually the row's value. The feedback never
     * echoes the copied text, since values may be secrets.
     */
    public RowActions copyValue(String label, IntFunction<String> text) {
        return copyReported(label, true, row -> new Copied(text.apply(row), "Copied value"));
    }

    /**
     * Like {@link #copy} (or {@link #copyValue} when {@code value}) with per-row feedback: {@link Copied#feedback()}
     * replaces the default message; a null text copies nothing but still shows the feedback.
     */
    public RowActions copyReported(String label, boolean value, IntFunction<Copied> rowCopy) {
        Runnable action = () -> copySelection(rowCopy, value);
        if (value) copyValue = action; else copy = action;
        items.add(new Item(label, action, true, false, value ? COPY_VALUE_KEY : COPY_KEY, MenuGroup.CLIPBOARD));
        return this;
    }

    /** Replaces the system clipboard, for headless tests. */
    public RowActions clipboard(Consumer<String> clipboard) {
        this.clipboard = clipboard;
        return this;
    }

    /** Feedback of the last copy (also shown as a toast). */
    public String lastCopyFeedback() {
        return lastCopyFeedback;
    }

    /**
     * Adds "Clear all…", shown only while there are rows; it asks for confirmation first.
     *
     * @param what plural noun for the confirmation, e.g. "rules"
     */
    public RowActions clearAll(String what, Runnable action) {
        items.add(new Item("Clear all…", () -> {
            int count = rowCount.getAsInt();
            if (count > 0 && confirmClear.test(count + " " + what)) action.run();
        }, false, true, null, MenuGroup.DELETE));
        return this;
    }

    /** Asks before clearing; replaceable in tests. */
    java.util.function.Predicate<String> confirmClear = this::askClear;

    private boolean askClear(String items) {
        return JOptionPane.showConfirmDialog(target, "Remove all " + items + "? This cannot be undone.", "Clear all",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
    }

    /** Installs mouse and keyboard bindings on the component. */
    public void install() {
        target.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { maybePopup(event); }
            @Override public void mouseReleased(MouseEvent event) { maybePopup(event); }

            @Override
            public void mouseClicked(MouseEvent event) {
                if (edit == null || !target.isEnabled() || event.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(event)) return;
                int row = rowAt.apply(event.getPoint());
                if (row < 0 || inlineEditable(event.getPoint())) return;
                select.accept(row);
                edit.run();
            }
        });
        if (edit != null) bindKey(KeyEvent.VK_ENTER, "ctw.rowEdit", edit);
        if (remove != null) bindKey(KeyEvent.VK_DELETE, "ctw.rowRemove", remove);
        for (Item item : keyed) bindKey(item.accelerator(), "ctw.row." + item.label(), item.action(), item.needsSelection());
        if (copy != null) {
            // The look and feel maps Ctrl+C / Cmd+C / COPY to "copy" and Ctrl+X / Shift+Delete / CUT to "cut";
            // replacing both keeps raw (possibly secret) cells off the clipboard.
            target.getActionMap().put("copy", editorAware(copy, "copy"));
            target.getActionMap().put("cut", editorAware(copy, "cut"));
        }
        if (copyValue != null) {
            target.getInputMap(JComponent.WHEN_FOCUSED).put(COPY_VALUE_KEY, "ctw.rowCopyValue");
            target.getActionMap().put("ctw.rowCopyValue", editorAware(copyValue, null));
        }
    }

    /** Builds the context menu as it would appear with the current selection. */
    public JPopupMenu menu() {
        boolean selected = hasSelection.getAsBoolean();
        List<MenuGroup.Entry> entries = new ArrayList<>();
        for (Item item : items) {
            if (item.needsSelection() && !selected || item.needsRows() && rowCount.getAsInt() == 0) continue; // hidden, not greyed: users read greyed items as available
            JMenuItem menuItem = new JMenuItem(item.label());
            if (item.accelerator() != null) menuItem.setAccelerator(item.accelerator()); // display only; the binding lives on the target
            menuItem.addActionListener(event -> item.action().run());
            entries.add(new MenuGroup.Entry(item.group(), menuItem));
        }
        return MenuGroup.popup(entries);
    }

    private void maybePopup(MouseEvent event) {
        if (!event.isPopupTrigger() || items.isEmpty() || !target.isEnabled()) return; // disabled = read-only
        int row = rowAt.apply(event.getPoint());
        if (row >= 0 && !isSelected.test(row)) select.accept(row);
        if (row < 0 && target instanceof JTable table) table.clearSelection();
        if (row < 0 && target instanceof JList<?> list) list.clearSelection();
        JPopupMenu menu = menu();
        if (menu.getComponentCount() > 0) menu.show(target, event.getX(), event.getY());
    }

    private boolean inlineEditable(Point point) {
        if (!(target instanceof JTable table)) return false;
        int row = table.rowAtPoint(point);
        int column = table.columnAtPoint(point);
        return row >= 0 && column >= 0 && table.isCellEditable(row, column);
    }

    private void copySelection(IntFunction<Copied> rowCopy, boolean value) {
        List<String> texts = new ArrayList<>();
        String feedback = null;
        for (int row : selectedModelRows.get()) {
            Copied copied = rowCopy.apply(row);
            if (copied == null) continue;
            if (copied.text() != null && !copied.text().isBlank()) texts.add(copied.text());
            if (feedback == null) feedback = copied.feedback();
        }
        if (texts.isEmpty()) {
            report(feedback == null || feedback.startsWith("Copied") ? "Nothing to copy" : feedback);
            return;
        }
        String joined = String.join("\n", texts);
        try {
            clipboard.accept(joined);
        } catch (IllegalStateException busy) {
            report("Clipboard is busy, try again");
            return;
        }
        if (texts.size() > 1) feedback = "Copied " + texts.size() + (value ? " values" : " lines");
        else if (feedback == null) feedback = "Copied " + (joined.length() > 60 ? joined.substring(0, 57) + "…" : joined);
        report(feedback);
    }

    private void report(String feedback) {
        lastCopyFeedback = feedback;
        Toast.show(target, feedback);
    }

    /** While a cell is being edited, the editor's own copy/cut wins so selected text can be copied. */
    private AbstractAction editorAware(Runnable action, String editorAction) {
        return new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (!target.isEnabled()) return;
                if (target instanceof JTable table && table.isEditing()) {
                    if (editorAction != null && table.getEditorComponent() instanceof JTextComponent editor) {
                        if ("cut".equals(editorAction)) editor.cut(); else editor.copy();
                    }
                    return;
                }
                if (hasSelection.getAsBoolean()) action.run();
            }
        };
    }

    private static void systemClipboard(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    private static int menuShortcutMask() {
        return GraphicsEnvironment.isHeadless() ? InputEvent.CTRL_DOWN_MASK : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
    }

    /** Ctrl (Cmd on macOS) + {@code key} + {@code extraModifiers}, as menu accelerators are shown. */
    public static KeyStroke menuShortcut(int key, int extraModifiers) {
        return KeyStroke.getKeyStroke(key, menuShortcutMask() | extraModifiers);
    }

    static final KeyStroke COPY_KEY = KeyStroke.getKeyStroke(KeyEvent.VK_C, menuShortcutMask());
    static final KeyStroke COPY_VALUE_KEY = KeyStroke.getKeyStroke(KeyEvent.VK_C, menuShortcutMask() | InputEvent.SHIFT_DOWN_MASK);

    private void bindKey(int key, String name, Runnable action) {
        bindKey(KeyStroke.getKeyStroke(key, 0), name, action, true);
    }

    private void bindKey(KeyStroke key, String name, Runnable action, boolean needsSelection) {
        target.getInputMap(JComponent.WHEN_FOCUSED).put(key, name);
        target.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (target.isEnabled() && (!needsSelection || hasSelection.getAsBoolean())) action.run();
            }
        });
    }
}
