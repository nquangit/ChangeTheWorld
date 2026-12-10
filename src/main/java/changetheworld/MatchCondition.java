package changetheworld;

import java.util.Objects;

public record MatchCondition(Field field, String name, Operator operator, String value, boolean negate) {
  public enum Field {
    QUERY_PARAM,
    HEADER,
    COOKIE,
    BODY
  }

  public enum Operator {
    EXISTS,
    EQUALS,
    CONTAINS,
    REGEX
  }

  public MatchCondition {
    field = Objects.requireNonNull(field, "Condition field");
    operator = Objects.requireNonNull(operator, "Condition operator");
    name = Objects.requireNonNullElse(name, "").trim();
    value = Objects.requireNonNullElse(value, "");
    if (field != Field.BODY && name.isEmpty())
      throw new IllegalArgumentException("Condition name is required");
    if (name.length() > 256 || value.length() > 4096)
      throw new IllegalArgumentException("Condition field too long");
  }
}
