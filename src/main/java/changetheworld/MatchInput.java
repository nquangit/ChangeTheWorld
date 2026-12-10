package changetheworld;

import burp.api.montoya.http.message.params.HttpParameterType;
import burp.api.montoya.http.message.requests.HttpRequest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Short-lived lazy request data used only while matching. */
public final class MatchInput {
  public static final int MAX_BODY_BYTES = 64 * 1024;

  record Values(boolean available, boolean failed, List<String> values) {}

  private final Rule.Request request;
  private final HttpRequest data;
  private Data<Map<String, List<String>>> query, headers, cookies;
  private Data<String> body;

  public MatchInput(Rule.Request request) {
    this(request, null);
  }

  public MatchInput(Rule.Request request, HttpRequest data) {
    this.request = Objects.requireNonNull(request, "Request");
    this.data = data;
  }

  public Rule.Request request() {
    return request;
  }

  Values values(MatchCondition.Field field, String name) {
    return switch (field) {
      case QUERY_PARAM -> values(query(), name);
      case HEADER -> values(headers(), name.toLowerCase(Locale.ROOT));
      case COOKIE -> values(cookies(), name);
      case BODY -> {
        Data<String> loaded = body();
        yield new Values(loaded.available, loaded.failed, List.of(loaded.value));
      }
    };
  }

  private static Values values(Data<Map<String, List<String>>> data, String name) {
    return new Values(
        data.available, data.failed, data.failed ? List.of() : data.value.getOrDefault(name, List.of()));
  }

  private Data<Map<String, List<String>>> query() {
    if (query != null) return query;
    try {
      Map<String, List<String>> values = new LinkedHashMap<>();
      if (data == null) {
        int q = request.path().indexOf('?');
        if (q >= 0 && q + 1 < request.path().length())
          for (String pair : request.path().substring(q + 1).split("&", -1)) {
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            add(values, decode(name), decode(value));
          }
      } else {
        for (var parameter : data.parameters(HttpParameterType.URL))
          add(values, decode(parameter.name()), decode(parameter.value()));
      }
      return query = Data.ok(freeze(values));
    } catch (RuntimeException e) {
      return query = Data.failed(Map.of());
    }
  }

  private Data<Map<String, List<String>>> headers() {
    if (headers != null) return headers;
    if (data == null) return headers = Data.unavailable(Map.of());
    try {
      Map<String, List<String>> values = new LinkedHashMap<>();
      for (var header : data.headers())
        add(values, header.name().toLowerCase(Locale.ROOT), header.value());
      return headers = Data.ok(freeze(values));
    } catch (RuntimeException e) {
      return headers = Data.failed(Map.of());
    }
  }

  private Data<Map<String, List<String>>> cookies() {
    if (cookies != null) return cookies;
    if (data == null) return cookies = Data.unavailable(Map.of());
    try {
      Map<String, List<String>> values = new LinkedHashMap<>();
      for (var parameter : data.parameters(HttpParameterType.COOKIE))
        add(values, parameter.name(), parameter.value());
      return cookies = Data.ok(freeze(values));
    } catch (RuntimeException e) {
      return cookies = Data.failed(Map.of());
    }
  }

  private Data<String> body() {
    if (body != null) return body;
    if (data == null) return body = Data.unavailable("");
    try {
      var source = data.body();
      byte[] bytes =
          source.length() > MAX_BODY_BYTES
              ? source.subArray(0, MAX_BODY_BYTES).getBytes()
              : source.getBytes();
      int length = Math.min(bytes.length, MAX_BODY_BYTES);
      return body = Data.ok(new String(bytes, 0, length, StandardCharsets.UTF_8));
    } catch (RuntimeException e) {
      return body = Data.failed("");
    }
  }

  private static String decode(String value) {
    try {
      return URLDecoder.decode(value, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return value;
    }
  }

  private static void add(Map<String, List<String>> values, String name, String value) {
    values.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
  }

  private static Map<String, List<String>> freeze(Map<String, List<String>> values) {
    values.replaceAll((key, value) -> List.copyOf(value));
    return Map.copyOf(values);
  }

  private record Data<T>(boolean available, boolean failed, T value) {
    private static <T> Data<T> ok(T value) {
      return new Data<>(true, false, value);
    }

    private static <T> Data<T> unavailable(T value) {
      return new Data<>(false, false, value);
    }

    private static <T> Data<T> failed(T value) {
      return new Data<>(true, true, value);
    }
  }
}
