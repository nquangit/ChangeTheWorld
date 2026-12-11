package changetheworld.ui;

import javax.swing.BorderFactory;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Color;
import java.util.Comparator;
import java.util.List;

/**
 * Context-menu groups, in menu order. Items are sorted by group, groups are split by separators, and each item gets a
 * thin left bar in its group's color plus a tinted foreground (Edit keeps the normal text color; Delete also gets a very
 * light red background). No group titles. Colors come in light/dark pairs via {@link UiTheme#pick}.
 *
 * <p>Limitation: a Look and Feel that paints menu text from its own defaults (ignoring {@code setForeground}) still shows
 * the bars and separators; the armed (hovered) item always uses the Look and Feel's selection colors.</p>
 */
public enum MenuGroup {
    /** Add…, Duplicate. */
    CREATE(0x3B82F6, 0x60A5FA, 0x1D4ED8, 0x93C5FD),
    /** Edit, Rename, Enable/Disable, Move, Send mode. */
    EDIT(0x9CA3AF, 0x6B7280, -1, -1),
    /** Copy placeholder/value, copy/paste rules. */
    CLIPBOARD(0xA855F7, 0xC084FC, 0x6B21A8, 0xD8B4FE),
    /** Run, Run to here, breakpoints, send with session. */
    RUN(0x22C55E, 0x4ADE80, 0x166534, 0x86EFAC),
    /** Suggest…, Auto-extract…, Analyze & apply, Convert/Promote to Access. */
    SUGGEST(0xF59E0B, 0xFBBF24, 0x92400E, 0xFCD34D),
    /** Remove, Delete…, Clear all…, Clear breakpoints. */
    DELETE(0xEF4444, 0xF87171, 0xB42318, 0xFCA5A5);

    private static final int DELETE_BACKGROUND_LIGHT = 0xFFF6F5;
    private static final int DELETE_BACKGROUND_DARK = 0x3A2524;

    private final int barLight;
    private final int barDark;
    private final int textLight;
    private final int textDark;

    MenuGroup(int barLight, int barDark, int textLight, int textDark) {
        this.barLight = barLight;
        this.barDark = barDark;
        this.textLight = textLight;
        this.textDark = textDark;
    }

    /** One menu item and its group. */
    public record Entry(MenuGroup group, JMenuItem item) {
    }

    /** Applies this group's bar, text color and (Delete) background to {@code item}; returns it. */
    public <T extends JMenuItem> T style(T item) {
        item.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, UiTheme.pick(new Color(barLight), new Color(barDark))), item.getBorder()));
        if (textLight >= 0) item.setForeground(UiTheme.pick(new Color(textLight), new Color(textDark)));
        if (this == DELETE) {
            item.setOpaque(true);
            item.setBackground(UiTheme.pick(new Color(DELETE_BACKGROUND_LIGHT), new Color(DELETE_BACKGROUND_DARK)));
        }
        item.putClientProperty(MenuGroup.class, this);
        return item;
    }

    /** Builds a popup: entries sorted by group (stable within a group), styled, with a separator between groups. */
    public static JPopupMenu popup(List<Entry> entries) {
        JPopupMenu menu = new JPopupMenu();
        MenuGroup previous = null;
        for (Entry entry : entries.stream().sorted(Comparator.comparing(Entry::group)).toList()) {
            if (previous != null && previous != entry.group()) menu.addSeparator();
            previous = entry.group();
            menu.add(entry.group().style(entry.item()));
        }
        return menu;
    }

    /** The group {@link #style} gave {@code item}, or null. */
    public static MenuGroup of(JMenuItem item) {
        return item.getClientProperty(MenuGroup.class) instanceof MenuGroup group ? group : null;
    }
}
