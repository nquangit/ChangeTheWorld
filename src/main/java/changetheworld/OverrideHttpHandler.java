package changetheworld;

import burp.api.montoya.core.Annotations;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.handler.*;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Semaphore;

/** One request-stage owner per transaction: Mock (Proxy only) and Router (its tool scope). */
public final class OverrideHttpHandler implements HttpHandler, AutoCloseable {
  private final RuleEngine engine;
  private final Router router;
  private final Diagnostics diagnostics;
  private final PendingOverrides pending = new PendingOverrides();
  private final Semaphore processing;
  private volatile boolean closed;

  public OverrideHttpHandler(RuleEngine engine, Diagnostics diagnostics) {
    this(engine, new Router(), diagnostics, new Semaphore(4));
  }

  public OverrideHttpHandler(RuleEngine engine, Router router, Diagnostics diagnostics) {
    this(engine, router, diagnostics, new Semaphore(4));
  }

  OverrideHttpHandler(RuleEngine engine, Diagnostics diagnostics, Semaphore processing) {
    this(engine, new Router(), diagnostics, processing);
  }

  OverrideHttpHandler(
      RuleEngine engine, Router router, Diagnostics diagnostics, Semaphore processing) {
    this.engine = engine;
    this.router = router;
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

  /**
   * Pipeline, decided once here: Mock (Proxy only; immediate wins outright) then Router (tools in
   * its scope). Upstream mock and route both keep a pending decision for the response stage.
   */
  @Override
  public RequestToBeSentAction handleHttpRequestToBeSent(HttpRequestToBeSent original) {
    if (closed) return RequestToBeSentAction.continueWith(original, original.annotations());
    Rule rule = null;
    Rule.Request request;
    MatchInput input;
    try {
      request = ResponseOverrides.request(original);
      input = new MatchInput(request, original);
      if (original.toolSource().isFromTool(ToolType.PROXY))
        rule = engine.match(input).orElse(null);
    } catch (Exception e) {
      diagnostics.message("Request matching failed (" + e.getClass().getSimpleName() + ")", true);
      return RequestToBeSentAction.continueWith(original, original.annotations());
    }
    if (rule != null && rule.executionMode() == Rule.ExecutionMode.IMMEDIATE)
      return immediate(original, rule, request);
    Router.Applied route = null;
    try {
      route = router.resolve(input, original.toolSource().toolType());
    } catch (Exception e) {
      diagnostics.message("Route matching failed (" + e.getClass().getSimpleName() + ")", true);
    }
    if (rule == null && route == null)
      return RequestToBeSentAction.continueWith(original, original.annotations());

    HttpRequest result = original;
    Annotations notes = original.annotations();
    if (route != null)
      try {
        result = Router.apply(result, route);
        notes = note(notes, route.note());
      } catch (Exception e) {
        diagnostics.message(
            "Route " + route.route().name() + " failed (" + e.getClass().getSimpleName()
                + "); request sent to its original host",
            true);
        result = original;
        route = null;
      }
    boolean needsResponse = rule != null || (route != null && route.route().rewriteResponse());
    if (needsResponse && !pending.put(original.messageId(), rule, request, route)) {
      if (rule != null)
        diagnostics.record(
            rule, request, false, "Pending response capacity reached; upstream override skipped");
      else diagnostics.message("Pending response capacity reached; response rewrite skipped", true);
      return RequestToBeSentAction.continueWith(result, notes);
    }
    if (rule == null) return RequestToBeSentAction.continueWith(result, notes);
    try {
      return RequestToBeSentAction.continueWith(
          ResponseOverrides.prepare(result, rule), note(notes, "CTW mock " + rule.name()));
    } catch (Exception e) {
      diagnostics.message(
          "Request cache preparation failed (" + e.getClass().getSimpleName() + ")", true);
      return RequestToBeSentAction.continueWith(result, notes);
    }
  }

  /** Adds a note visible in Proxy history; annotations never affect the traffic itself. */
  static Annotations note(Annotations annotations, String text) {
    if (annotations == null) return null;
    try {
      String existing = annotations.notes();
      return annotations.withNotes(
          existing == null || existing.isBlank() ? text : existing + " | " + text);
    } catch (RuntimeException e) {
      return annotations;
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
      var action =
          RequestToBeSentAction.spoof(
              result, note(original.annotations(), "CTW mock " + rule.name()));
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
    // Only messages that got a request-stage decision are touched, whatever the tool.
    if (closed) return ResponseReceivedAction.continueWith(original, original.annotations());
    PendingOverrides.Decision decision = pending.take(original.messageId());
    // Immediate, unmatched, expired and duplicate callbacks have no pending decision.
    if (decision == null)
      return ResponseReceivedAction.continueWith(original, original.annotations());
    HttpResponse base = original;
    if (decision.route() != null)
      try {
        base = Router.rewrite(original, decision.route());
      } catch (Exception e) {
        diagnostics.message(
            "Route response rewrite failed (" + e.getClass().getSimpleName() + ")", true);
      }
    if (decision.rule() == null)
      return ResponseReceivedAction.continueWith(base, original.annotations());
    boolean acquired = processing.tryAcquire();
    try {
      if (!acquired) throw new IllegalStateException("Override capacity reached");
      HttpResponse result = ResponseOverrides.replace(base, decision.rule(), decision.request());
      var action = ResponseReceivedAction.continueWith(result, original.annotations());
      diagnostics.record(decision.rule(), decision.request(), true, null);
      return action;
    } catch (Exception e) {
      String reason =
          e instanceof java.io.IOException
              ? e.getMessage()
              : "Response processing failed (" + e.getClass().getSimpleName() + ")";
      diagnostics.record(decision.rule(), decision.request(), false, reason);
      return ResponseReceivedAction.continueWith(base, original.annotations());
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
