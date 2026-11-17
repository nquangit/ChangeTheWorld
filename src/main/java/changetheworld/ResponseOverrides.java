package changetheworld;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import java.util.*;

/** Stateless Montoya message adapter; all rule decisions are made by the request-stage owner. */
public final class ResponseOverrides {
  private ResponseOverrides() {}

  public static Rule.Request request(HttpRequest r) {
    var service = r.httpService();
    return new Rule.Request(
        service.secure() ? "https" : "http", service.host(), service.port(), r.method(), r.path());
  }

  public static HttpResponse replace(HttpResponse original, Rule rule, Rule.Request request)
      throws java.io.IOException {
    Content.Response result =
        Content.replace(
            rule,
            request,
            new Content.Response(
                original.statusCode(),
                original.reasonPhrase(),
                original.headers().stream()
                    .map(h -> new Content.Header(h.name(), h.value()))
                    .toList(),
                new byte[0]));
    HttpResponse modified = original.withBody(ByteArray.byteArray(result.body()));
    for (var header : original.headers()) modified = modified.withRemovedHeader(header.name());
    modified =
        modified
            .withStatusCode((short) result.status())
            .withReasonPhrase(result.reason())
            .withRemovedHeader("Content-Length");
    for (var h : result.headers()) modified = modified.withAddedHeader(h.name(), h.value());
    return modified;
  }

  public static HttpResponse nativeResponse(Content.Response response, String version) {
    StringBuilder head =
        new StringBuilder("HTTP/1.1 " + response.status() + " " + response.reason() + "\r\n");
    for (var h : response.headers())
      head.append(h.name()).append(": ").append(h.value()).append("\r\n");
    byte[]
        headers = head.append("\r\n").toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
        body = response.body();
    byte[] message = Arrays.copyOf(headers, headers.length + body.length);
    System.arraycopy(body, 0, message, headers.length, body.length);
    HttpResponse result = HttpResponse.httpResponse(ByteArray.byteArray(message));
    return result.withHttpVersion("HTTP/2".equals(version) ? "HTTP/2" : "HTTP/1.1");
  }

  public static HttpRequest prepare(HttpRequest original, Rule rule) {
    if (!rule.noCache() || original.method().equalsIgnoreCase("HEAD")) return original;
    HttpRequest result = original;
    for (var header : original.headers())
      if (Set.of(
              "if-none-match", "if-modified-since", "if-range", "range", "cache-control", "pragma")
          .contains(header.name().toLowerCase(Locale.ROOT)))
        result = result.withRemovedHeader(header.name());
    return result
        .withAddedHeader("Cache-Control", "no-cache")
        .withAddedHeader("Pragma", "no-cache");
  }
}
