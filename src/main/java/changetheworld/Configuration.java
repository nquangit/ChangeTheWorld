package changetheworld;

import com.google.gson.*;
import java.util.*;

public record Configuration(int schemaVersion, boolean enabled, boolean debug, List<Rule> rules) {
  public static final int MAX_JSON = 32 * 1024 * 1024;
  private static final Gson JSON =
      new GsonBuilder()
          .registerTypeAdapter(
              Rule.ExecutionMode.class,
              (JsonDeserializer<Rule.ExecutionMode>)
                  (value, type, context) -> Rule.ExecutionMode.valueOf(value.getAsString()))
          .setStrictness(Strictness.STRICT)
          .setPrettyPrinting()
          .disableHtmlEscaping()
          .create();

  public Configuration {
    if (schemaVersion != 1 && schemaVersion != 2)
      throw new IllegalArgumentException("Unsupported configuration schema");
    schemaVersion = 2;
    if (rules == null || rules.size() > 500)
      throw new IllegalArgumentException("Configuration allows at most 500 rules");
    rules = List.copyOf(rules);
    Set<UUID> ids = new HashSet<>();
    long estimatedSize = 256;
    for (Rule rule : rules) {
      for (String value :
          List.of(
              rule.name(),
              rule.protocol(),
              rule.host(),
              rule.method(),
              rule.path(),
              rule.content(),
              rule.file(),
              rule.contentType(),
              rule.responseHeaders())) estimatedSize += escapedSize(value);
      estimatedSize += 1024;
      if (estimatedSize > MAX_JSON)
        throw new IllegalArgumentException("Configuration exceeds 32 MiB");
      if (!ids.add(rule.id())) throw new IllegalArgumentException("Duplicate rule ID");
      rule.compile();
    }
  }

  private static long escapedSize(String value) {
    long count = value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < 32) count += 5;
      else if (c == '"' || c == '\\') count++;
    }
    return count;
  }

  public static Configuration empty() {
    return new Configuration(2, true, false, List.of());
  }

  public String toJson() {
    String result = JSON.toJson(this);
    if (result.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_JSON)
      throw new IllegalArgumentException("Configuration exceeds 32 MiB");
    return result;
  }

  public static Configuration fromJson(String json) {
    if (json == null || json.length() > MAX_JSON)
      throw new IllegalArgumentException("Invalid configuration size");
    try (var reader = new com.google.gson.stream.JsonReader(new java.io.StringReader(json))) {
      reader.setNestingLimit(16);
      Configuration result = JSON.fromJson(reader, Configuration.class);
      if (reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT)
        throw new IllegalArgumentException("Trailing JSON content");
      if (result == null) throw new IllegalArgumentException("Empty configuration");
      return result;
    } catch (RuntimeException | java.io.IOException e) {
      throw new IllegalArgumentException("Invalid configuration JSON", e);
    }
  }
}
