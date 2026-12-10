package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.TableCellRenderer;
import org.junit.jupiter.api.Test;

class RuleTestResultsTest {
  @Test
  void trafficTextCannotEnableSwingHtmlAndWinnerIsHighlighted() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          JPanel content =
              RuleTestResults.content(
                  List.of(
                      new RuleEngine.Explanation(
                          "<html><b>traffic</b>", true, "<html>matched", true)));
          JTable table = descendant(content, JTable.class);
          assertNotNull(table);
          assertEquals("<html><b>traffic</b>", table.getValueAt(0, 0));
          for (int column = 0; column < table.getColumnCount(); column++) {
            TableCellRenderer renderer = table.getCellRenderer(0, column);
            Component cell = renderer.getTableCellRendererComponent(
                table, table.getValueAt(0, column), false, false, 0, column);
            assertEquals(Boolean.TRUE, ((JComponent) cell).getClientProperty("html.disable"));
            assertTrue(cell.getFont().isBold());
          }
          for (JLabel label : descendants(content, JLabel.class))
            assertEquals(Boolean.TRUE, label.getClientProperty("html.disable"));
        });
  }

  private static <T> T descendant(Container root, Class<T> type) {
    return descendants(root, type).stream().findFirst().orElse(null);
  }

  private static <T> java.util.List<T> descendants(Container root, Class<T> type) {
    java.util.List<T> found = new java.util.ArrayList<>();
    for (Component child : root.getComponents()) {
      if (type.isInstance(child)) found.add(type.cast(child));
      if (child instanceof Container container) found.addAll(descendants(container, type));
    }
    return found;
  }
}
