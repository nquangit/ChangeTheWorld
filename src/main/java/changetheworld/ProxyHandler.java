package changetheworld;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.proxy.http.*;
import java.util.*;
import java.util.concurrent.Semaphore;

public final class ProxyHandler implements ProxyResponseHandler, ProxyRequestHandler {
  private final RuleEngine engine;
  private final Diagnostics diagnostics;
  private final Semaphore processing = new Semaphore(4);

  public ProxyHandler(RuleEngine engine, Diagnostics diagnostics) {
    this.engine = engine;
    this.diagnostics = diagnostics;
  }

  public static Rule.Request request(HttpRequest r) {
    var service = r.httpService();
    return new Rule.Request(
        service.secure() ? "https" : "http", service.host(), service.port(), r.method(), r.path());
  }

  @Override
  public ProxyResponseReceivedAction handleResponseReceived(InterceptedResponse response) {
    return ProxyResponseReceivedAction.continueWith(response, response.annotations());
  }

  @Override
  public ProxyResponseToBeSentAction handleResponseToBeSent(InterceptedResponse response) {
    return ProxyResponseToBeSentAction.continueWith(apply(response), response.annotations());
  }

  public HttpResponse apply(InterceptedResponse original) {
    Rule rule = null;
    Rule.Request request = null;
    boolean acquired = false;
    try {
      request = request(original.initiatingRequest());
      rule = engine.match(request).orElse(null);
      if (rule == null) return original;
      acquired = processing.tryAcquire();
      if (!acquired)
        throw new IllegalStateException("Override capacity reached; original retained");
      // The old body is never read by the extension; only headers/status are needed.
      var source =
          new Content.Response(
              original.statusCode(),
              original.reasonPhrase(),
              original.headers().stream()
                  .map(h -> new Content.Header(h.name(), h.value()))
                  .toList(),
              new byte[0]);
      Content.Response result = Content.replace(rule, request, source);
      HttpResponse modified = original.withBody(ByteArray.byteArray(result.body()));
      for (var header : original.headers()) modified = modified.withRemovedHeader(header.name());
      modified = modified.withStatusCode((short) result.status()).withReasonPhrase(result.reason());
      // withBody may add a length header; rebuild it once, deterministically.
      modified = modified.withRemovedHeader("Content-Length");
      for (var h : result.headers()) modified = modified.withAddedHeader(h.name(), h.value());
      diagnostics.record(rule, request, true, null);
      return modified;
    } catch (Exception e) {
      if (rule != null && request != null) diagnostics.record(rule, request, false, safeReason(e));
      else
        diagnostics.message(
            "Proxy response processing failed: " + e.getClass().getSimpleName(), true);
      return original;
    } finally {
      if (acquired) processing.release();
    }
  }

  private String safeReason(Exception e) {
    // Never print raw parser input, URLs, bodies or stack traces.
    if (e instanceof java.io.IOException || e instanceof IllegalStateException)
      return e.getMessage();
    return "Processing failed (" + e.getClass().getSimpleName() + ")";
  }

  @Override
  public ProxyRequestReceivedAction handleRequestReceived(InterceptedRequest request) {
    return ProxyRequestReceivedAction.continueWith(request, request.annotations());
  }

  @Override
  public ProxyRequestToBeSentAction handleRequestToBeSent(InterceptedRequest request) {
    return ProxyRequestToBeSentAction.continueWith(prepare(request), request.annotations());
  }

  public HttpRequest prepare(HttpRequest original) {
    try {
      Rule rule = engine.match(request(original)).orElse(null);
      if (rule == null || !rule.noCache() || original.method().equalsIgnoreCase("HEAD"))
        return original;
      HttpRequest result = original;
      for (var header : original.headers())
        if (Set.of(
                "if-none-match",
                "if-modified-since",
                "if-range",
                "range",
                "cache-control",
                "pragma")
            .contains(header.name().toLowerCase(Locale.ROOT)))
          result = result.withRemovedHeader(header.name());
      return result
          .withAddedHeader("Cache-Control", "no-cache")
          .withAddedHeader("Pragma", "no-cache");
    } catch (Exception e) {
      diagnostics.message(
          "Request cache preparation failed: " + e.getClass().getSimpleName(), true);
      return original;
    }
  }
}
