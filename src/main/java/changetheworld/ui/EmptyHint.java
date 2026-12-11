package changetheworld.ui;

import javax.swing.JComponent;
import javax.swing.JLayer;
import javax.swing.JScrollPane;
import javax.swing.plaf.LayerUI;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.ListModel;
import javax.swing.UIManager;
import javax.swing.table.TableModel;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/** Tables and lists that paint one short hint (e.g. "Right-click to add a rule") while they are empty. */
public final class EmptyHint {
    private EmptyHint() {
    }

    /** Creates a table that shows {@code hint} while it has no rows. */
    public static JTable table(TableModel model, String hint) {
        return new JTable(model) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (getRowCount() == 0) paintHint(this, graphics, hint);
            }
        };
    }

    /** Creates a list that shows {@code hint} while it has no items. */
    public static <T> JList<T> list(ListModel<T> model, String hint) {
        return new JList<>(model) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (getModel().getSize() == 0) paintHint(this, graphics, hint);
            }
        };
    }

    /** Wraps an existing table in a scroll pane that paints {@code hint} below the header while the table is empty. */
    public static JComponent wrap(JTable table, String hint) {
        table.setFillsViewportHeight(true);
        JLayer<JScrollPane> layer = new JLayer<>(new JScrollPane(table), new LayerUI<>() {
            @Override
            public void paint(Graphics graphics, JComponent component) {
                super.paint(graphics, component);
                if (table.getRowCount() > 0) return;
                int header = table.getTableHeader() == null ? 0 : table.getTableHeader().getHeight();
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.translate(0, header);
                    paintHint(table, g, hint, new Rectangle(0, 0, component.getWidth(), component.getHeight()));
                } finally {
                    g.dispose();
                }
            }
        });
        table.getModel().addTableModelListener(event -> layer.repaint());
        return layer;
    }

    private static void paintHint(JComponent component, Graphics graphics, String hint) {
        paintHint(component, graphics, hint, component.getVisibleRect());
    }

    private static void paintHint(JComponent component, Graphics graphics, String hint, Rectangle visible) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Color color = UIManager.getColor("Label.disabledForeground");
            g.setColor(color == null ? Color.GRAY : color);
            g.setFont(component.getFont());
            int x = visible.x + Math.max(8, (visible.width - g.getFontMetrics().stringWidth(hint)) / 2);
            g.drawString(hint, x, visible.y + 12 + g.getFontMetrics().getAscent());
        } finally {
            g.dispose();
        }
    }
}
