package changetheworld;

/** Char sequence that aborts regex work after a shared monotonic deadline. */
public final class TimedCharSequence implements CharSequence {
  private static final int CHECK_MASK = 255;

  private final CharSequence value;
  private final int start, end;
  private final State state;

  public TimedCharSequence(CharSequence value, long deadlineNanos) {
    this(value, 0, value.length(), new State(deadlineNanos));
  }

  private TimedCharSequence(CharSequence value, int start, int end, State state) {
    this.value = value;
    this.start = start;
    this.end = end;
    this.state = state;
  }

  @Override
  public int length() {
    return end - start;
  }

  @Override
  public char charAt(int index) {
    if (index < 0 || index >= length()) throw new IndexOutOfBoundsException(index);
    if ((state.calls++ & CHECK_MASK) == 0
        && (Thread.currentThread().isInterrupted()
            || System.nanoTime() - state.deadlineNanos >= 0)) throw new Timeout();
    return value.charAt(start + index);
  }

  @Override
  public CharSequence subSequence(int begin, int finish) {
    if (begin < 0 || finish < begin || finish > length())
      throw new IndexOutOfBoundsException(begin + ".." + finish);
    return new TimedCharSequence(value, start + begin, start + finish, state);
  }

  @Override
  public String toString() {
    return value.subSequence(start, end).toString();
  }

  private static final class State {
    private final long deadlineNanos;
    private int calls;

    private State(long deadlineNanos) {
      this.deadlineNanos = deadlineNanos;
    }
  }

  public static final class Timeout extends RuntimeException {
    private Timeout() {
      super("deadline exceeded", null, false, false);
    }
  }
}
