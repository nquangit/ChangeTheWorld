package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class ConditionTableTest {
  @Test
  void loadingNewConditionsCancelsAnOpenCellEdit() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          ConditionTable table = new ConditionTable(() -> {});
          MatchCondition first =
              new MatchCondition(MatchCondition.Field.HEADER, "A", MatchCondition.Operator.EQUALS, "a", false);
          MatchCondition next =
              new MatchCondition(MatchCondition.Field.HEADER, "B", MatchCondition.Operator.EQUALS, "b", false);
          table.setConditions(List.of(first));
          assertTrue(table.editCellAt(0, ConditionTable.VALUE_COLUMN));
          table.setConditions(List.of(next));
          assertFalse(table.isEditing());
          assertEquals(List.of(next), table.conditions());
        });
  }

  @Test
  void bodyDisablesNameAndExistsDisablesValue() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          AtomicInteger changes = new AtomicInteger();
          ConditionTable table = new ConditionTable(changes::incrementAndGet);
          table.setConditions(
              List.of(
                  new MatchCondition(
                      MatchCondition.Field.HEADER,
                      "X-Test",
                      MatchCondition.Operator.EQUALS,
                      "yes",
                      false)));

          table.setValueAt(MatchCondition.Field.BODY, 0, ConditionTable.FIELD_COLUMN);
          assertFalse(table.getModel().isCellEditable(0, ConditionTable.NAME_COLUMN));
          table.setValueAt(MatchCondition.Operator.EXISTS, 0, ConditionTable.OPERATOR_COLUMN);
          assertFalse(table.getModel().isCellEditable(0, ConditionTable.VALUE_COLUMN));
          assertEquals(
              List.of(
                  new MatchCondition(
                      MatchCondition.Field.BODY,
                      "",
                      MatchCondition.Operator.EXISTS,
                      "",
                      false)),
              table.conditions());
          assertEquals(2, changes.get());
        });
  }
}
