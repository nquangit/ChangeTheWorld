package changetheworld;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class TimedCharSequenceTest {
  @Test
  void catastrophicBacktrackingStopsAtDeadline() {
    CharSequence input =
        new TimedCharSequence("a".repeat(20_000) + "!", System.nanoTime() + 1_000_000L);
    assertThrows(
        TimedCharSequence.Timeout.class,
        () -> Pattern.compile("(a+)+$").matcher(input).find());
  }
}
