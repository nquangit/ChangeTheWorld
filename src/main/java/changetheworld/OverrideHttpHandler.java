package changetheworld;

import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.handler.*;
import burp.api.montoya.http.message.responses.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Semaphore;

/** One request-stage owner per transaction; only Proxy traffic can be changed. */
public final class OverrideHttpHandler implements HttpHandler, AutoCloseable {
  private final RuleEngine engine;
  private final Diagnostics diagnostics;
  private final PendingOverrides pending = new PendingOverrides();
  private final Semaphore processing;
  private volatile boolean closed;

  public OverrideHttpHandler(RuleEngine engine, Diagnostics diagnostics) {
    this(engine, diagnostics, new Semaphore(4));
  }

  OverrideHttpHandler(RuleEngine engine, Diagnostics diagnostics, Semaphore processing) {
    this.engine = engine;
    this.diagnostics = diagnostics;
    this.processing = processing;
  }

  /** Exercises the actual Burp factory before allowing traffic to use immediate mode. */
  public static void verifySpoofSupport() {
    var action =
        RequestToBeSentAction.spoof(HttpResponse.httpResponse("HTTP/1.1 204 No Content\r\n\r\n"));
    if (action == null || action.action() != RequestAction.SPOOF_RESPONSE)
      throw new UnsupportedOperationException("Native response spoofing unavailable");
  }

  @Override
  public RequestToBeSentAction handleHttpRequestToBeSent(HttpRequestToBeSent original) {
    if (closed || !original.toolSource().isFromTool(ToolType.PROXY))
      return RequestToBeSentAction.continueWith(original, original.annotations());
    Rule rule;
    Rule.Request request;
    try {
      request = ResponseOverrides.request(original);
      rule = engine.match(new MatchInput(request, original)).orElse(null);
    } catch (Exception e) {
      diagnostics.message("Request matching failed (" + e.getClass().getSimpleName() + ")", true);
      return RequestToBeSentAction.continueWith(original, original.annotations());
    }
    if (rule == null) return RequestToBeSentAction.continueWith(original, original.annotations());
    if (rule.executionMode() == Rule.ExecutionMode.IMMEDIATE)
      return immediate(original, rule, request);
    if (!pending.put(original.messageId(), rule, request)) {
      diagnostics.record(
          rule, request, false, "Pending response capacity reached; upstream override skipped");
      return RequestToBeSentAction.continueWith(original, original.annotations());
    }
    try {
      return RequestToBeSentAction.continueWith(
          ResponseOverrides.prepare(original, rule), original.annotations());
    } catch (Exception e) {
      diagnostics.message(
          "Request cache preparation failed (" + e.getClass().getSimpleName() + ")", true);
      return RequestToBeSentAction.continueWith(original, original.annotations());
    }
  }

  private RequestToBeSentAction immediate(
      HttpRequestToBeSent original, Rule rule, Rule.Request request) {
    boolean acquired = processing.tryAcquire();
    try {
      if (!acquired) throw new IllegalStateException("Override capacity reached");
      HttpResponse result =
          ResponseOverrides.nativeResponse(
              Content.immediate(rule, request), original.httpVersion());
      var action = RequestToBeSentAction.spoof(result, original.annotations());
      diagnostics.record(rule, request, true, null);
      return action;
    } catch (Exception | LinkageError e) {
      diagnostics.record(
          rule,
          request,
          false,
          "Immediate response failed (" + e.getClass().getSimpleName() + "); upstream suppressed");
      try {
        byte[] body =
            "ChangeTheWorld could not generate this local response. See extension diagnostics.\n"
                .getBytes(StandardCharsets.UTF_8);
        var headers =
            List.of(
                new Content.Header("Content-Type", "text/plain; charset=utf-8"),
                new Content.Header("Cache-Control", "no-store"),
                new Content.Header("Content-Length", Integer.toString(body.length)));
        if (request.method().equalsIgnoreCase("HEAD")) body = new byte[0];
        return RequestToBeSentAction.spoof(
            ResponseOverrides.nativeResponse(
                new Content.Response(502, "Bad Gateway", headers, body), original.httpVersion()),
            original.annotations());
      } catch (Exception | LinkageError failure) {
        diagnostics.message(
            "Native local error response unavailable; request dropped to prevent upstream fallback",
            true);
        return RequestToBeSentAction.drop(original.annotations());
      }
    } finally {
      if (acquired) processing.release();
    }
  }

  @Override
  public ResponseReceivedAction handleHttpResponseReceived(HttpResponseReceived original) {
    if (closed || !original.toolSource().isFromTool(ToolType.PROXY))
      return ResponseReceivedAction.continueWith(original, original.annotations());
    PendingOverrides.Decision decision = pending.take(original.messageId());
    // Immediate, unmatched, expired and duplicate callbacks have no pending response-mode decision.
    if (decision == null)
      return ResponseReceivedAction.continueWith(original, original.annotations());
    boolean acquired = processing.tryAcquire();
    try {
      if (!acquired) throw new IllegalStateException("Override capacity reached");
      HttpResponse result =
          ResponseOverrides.replace(original, decision.rule(), decision.request());
      var action = ResponseReceivedAction.continueWith(result, original.annotations());
      diagnostics.record(decision.rule(), decision.request(), true, null);
      return action;
    } catch (Exception e) {
      String reason =
          e instanceof java.io.IOException
              ? e.getMessage()
              : "Response processing failed (" + e.getClass().getSimpleName() + ")";
      diagnostics.record(decision.rule(), decision.request(), false, reason);
      return ResponseReceivedAction.continueWith(original, original.annotations());
    } finally {
      if (acquired) processing.release();
    }
  }

  @Override
  public void close() {
    closed = true;
    pending.clear();
  }
}
