package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.*;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.Test;

class RuleTableTest {
  private MainPanel.RuleTable table() {
    MainPanel.RuleTable table =
        new MainPanel.RuleTable(
            new DefaultTableModel(
                new Object[][] {{true, CoreTest.rule(), 0L}}, new Object[] {"On", "Rule", "Hits"}));
    table.getColumnModel().getColumn(1).setCellRenderer(new MainPanel.RuleCell());
    return table;
  }

  @Test
  void themeResetsCannotCollapseRowsOrPerRowOverrides() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          MainPanel.RuleTable table = table();
          for (int height : new int[] {16, 20, 24}) {
            table.setRowHeight(height);
            table.setRowHeight(0, height);
            UiTest.assertRuleLinesFit(table);
          }
          table.setRowMargin(8);
          UiTest.assertRuleLinesFit(table);
          table.updateUI();
          table.setRowHeight(20);
          ((DefaultTableModel) table.getModel()).fireTableRowsUpdated(0, 0);
          UiTest.assertRuleLinesFit(table);
        });
  }

  @Test
  void fontsScaleRendererAndRowTogetherAfterThemeChanges() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          MainPanel.RuleTable table = table();
          for (int size : new int[] {12, 18, 28, 12}) {
            Font font = new Font(Font.DIALOG, Font.PLAIN, size);
            table.setFont(font);
            table.setRowHeight(20);
            UiTest.assertRuleLinesFit(table);
            Container renderer =
                (Container) table.prepareRenderer(table.getCellRenderer(0, 1), 0, 1);
            for (Component child : renderer.getComponents())
              assertTrue(child.getFont().getSize() >= Math.max(11, size - 1));
          }
          assertEquals(88, table.getRowHeight());
        });
  }

  @Test
  void dirtyRuleGetsUnsavedMarkerWithoutChangingFourLineLayout() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          MainPanel.RuleTable table = table();
          Rule rule = (Rule) table.getModel().getValueAt(0, 1);
          table.setDirtyRule(rule.id());

          Container renderer =
              (Container) table.prepareRenderer(table.getCellRenderer(0, 1), 0, 1);
          assertEquals("● " + rule.name(), ((JLabel) renderer.getComponent(0)).getText());
          assertEquals(4, renderer.getComponentCount());
          UiTest.assertRuleLinesFit(table);
        });
  }
}
