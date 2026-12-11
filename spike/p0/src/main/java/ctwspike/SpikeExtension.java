package ctwspike;

import burp.api.montoya.BurpExtension;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.*;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.proxy.ProxyHttpRequestResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * P0 spike: probes Montoya runtime behaviour. Scenario is chosen by the request header
 * X-Spike-Scenario; control actions use host "spike.control". Writes JSON lines to
 * ${ctw.spike.dir}/spike-log.jsonl. Not part of ChangeTheWorld.
 */
public class SpikeExtension implements BurpExtension {
  /** Control path prefix; any resolvable host works because the handler spoofs before connecting. */
  static final String CONTROL = "/__spike";
  MontoyaApi api;
  Path dir;
  int portB, portC;

  @Override
  public void initialize(MontoyaApi api) {
    this.api = api;
    api.extension().setName("CTW spike P0");
    dir = Path.of(System.getProperty("ctw.spike.dir", System.getProperty("java.io.tmpdir")));
    portB = Integer.getInteger("ctw.spike.portB", 18081);
    portC = Integer.getInteger("ctw.spike.portC", 18443);
    try {
      api.proxy().disableIntercept();
    } catch (Exception ignored) {
    }
    api.http().registerHttpHandler(new Handler());
    try {
      Files.writeString(dir.resolve("project-options.json"), api.burpSuite().exportProjectOptionsAsJson());
      Files.writeString(dir.resolve("user-options.json"), api.burpSuite().exportUserOptionsAsJson());
      Files.writeString(
          dir.resolve("ready.json"),
          J.o("burp", api.burpSuite().version().toString(), "project", api.project().name()));
    } catch (Exception e) {
      api.logging().logToError("spike: cannot write ready files: " + e);
    }
    api.logging().logToOutput("CTW spike P0 loaded");
  }

  synchronized void log(String json) {
    try {
      Files.writeString(dir.resolve("spike-log.jsonl"), json + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    } catch (IOException ignored) {
    }
  }

  static String svc(HttpService s) {
    return s == null ? null : (s.secure() ? "https://" : "http://") + s.host() + ":" + s.port();
  }

  class Handler implements HttpHandler {
    @Override
    public RequestToBeSentAction handleHttpRequestToBeSent(HttpRequestToBeSent r) {
      String scenario = r.headerValue("X-Spike-Scenario");
      log(J.o("phase", "req", "tool", r.toolSource().toolType().name(), "msgId", r.messageId(),
          "spikeId", r.headerValue("X-Spike-Id"), "scenario", scenario, "method", r.method(),
          "url", r.url(), "svc", svc(r.httpService()), "httpVersion", r.httpVersion(),
          "hostHeader", r.headerValue("Host"), "mr", r.headerValue("X-MR"),
          "upgrade", r.headerValue("Upgrade")));
      if (r.pathWithoutQuery().startsWith(CONTROL)) return control(r);
      if (scenario == null) return RequestToBeSentAction.continueWith(r);
      HttpRequest out = r;
      switch (scenario) {
        case "spoof" -> {
          return RequestToBeSentAction.spoof(json(200, J.o("spoofed", true, "tool", r.toolSource().toolType().name())), r.annotations());
        }
        case "route-http" -> out = r.withService(HttpService.httpService("127.0.0.1", portB, false));
        case "route-http-host" ->
            out = r.withService(HttpService.httpService("127.0.0.1", portB, false)).withUpdatedHeader("Host", "127.0.0.1:" + portB);
        case "route-tls-sni" ->
            out = r.withService(HttpService.httpService("sni-target.test", portC, true)).withUpdatedHeader("Host", "sni-target.test:" + portC);
        case "route-resolve" ->
            out = r.withService(HttpService.httpService("resolve-me.test", portB, false)).withUpdatedHeader("Host", "resolve-me.test:" + portB);
        case "route-upstream" ->
            out = r.withService(HttpService.httpService("via-upstream.test", portB, false)).withUpdatedHeader("Host", "via-upstream.test:" + portB);
        case "route-path" ->
            out = r.withService(HttpService.httpService("127.0.0.1", portB, false)).withUpdatedHeader("Host", "127.0.0.1:" + portB)
                .withPath("/rewritten" + r.path());
        default -> {}
      }
      return RequestToBeSentAction.continueWith(out, r.annotations().withNotes("spike " + scenario));
    }

    @Override
    public ResponseReceivedAction handleHttpResponseReceived(HttpResponseReceived r) {
      HttpRequest init = r.initiatingRequest();
      log(J.o("phase", "resp", "tool", r.toolSource().toolType().name(), "msgId", r.messageId(),
          "spikeId", init == null ? null : init.headerValue("X-Spike-Id"), "status", (int) r.statusCode(),
          "initSvc", init == null ? null : svc(init.httpService()),
          "initHost", init == null ? null : init.headerValue("Host"),
          "initPath", init == null ? null : init.path(), "bodyLen", r.body().length()));
      return ResponseReceivedAction.continueWith(r, r.annotations());
    }
  }

  static HttpResponse json(int status, String body) {
    byte[] b = body.getBytes(StandardCharsets.UTF_8);
    return HttpResponse.httpResponse(ByteArray.byteArray(
        ("HTTP/1.1 " + status + " OK\r\nContent-Type: application/json\r\nCache-Control: no-store\r\nContent-Length: " + b.length + "\r\n\r\n" + body)
            .getBytes(StandardCharsets.UTF_8)));
  }

  RequestToBeSentAction control(HttpRequestToBeSent r) {
    String path = r.pathWithoutQuery().substring(CONTROL.length());
    Map<String, String> q = new HashMap<>();
    String query = r.query();
    if (query != null && !query.isEmpty())
      for (String kv : query.split("&")) {
        int i = kv.indexOf('=');
        q.put(i < 0 ? kv : kv.substring(0, i), i < 0 ? "" : kv.substring(i + 1));
      }
    String result;
    try {
      result = switch (path) {
        case "/persist-write" -> persistWrite(q.getOrDefault("set", "A"), Integer.parseInt(q.getOrDefault("n", "1000")), Integer.parseInt(q.getOrDefault("size", "16384")));
        case "/persist-read" -> persistRead(q.getOrDefault("set", "A"));
        case "/history-stats" -> historyStats();
        case "/history-inspect" -> historyInspect(q.getOrDefault("prefix", ""));
        case "/ext-send" -> extSend(q.getOrDefault("scenario", "route-http-host"));
        case "/repeater-prepare" -> repeaterPrepare();
        case "/options-import" -> {
          api.burpSuite().importProjectOptionsFromJson(r.bodyToString());
          yield "{\"dns\":" + api.burpSuite().exportProjectOptionsAsJson("project_options.dns")
              + ",\"upstream\":" + api.burpSuite().exportProjectOptionsAsJson("project_options.connections.upstream_proxy")
              + ",\"mr\":" + api.burpSuite().exportProjectOptionsAsJson("proxy.match_replace_rules") + "}";
        }
        case "/shutdown" -> {
          new Thread(() -> {
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            api.burpSuite().shutdown();
          }).start();
          yield J.o("shutdown", true);
        }
        default -> J.o("error", "unknown action " + path);
      };
    } catch (Throwable t) {
      result = J.o("error", t.toString());
    }
    return RequestToBeSentAction.spoof(json(200, result), r.annotations());
  }

  static long heap() {
    Runtime rt = Runtime.getRuntime();
    for (int i = 0; i < 3; i++) System.gc();
    return rt.totalMemory() - rt.freeMemory();
  }

  static String sha(byte[] b) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
  }

  String persistWrite(String set, int n, int size) throws Exception {
    PersistedObject root = api.persistence().extensionData();
    PersistedObject child = PersistedObject.persistedObject();
    root.setChildObject("spike." + set, child);
    child = root.getChildObject("spike." + set);
    long h0 = heap();
    Random rnd = new Random(42);
    long t0 = System.nanoTime();
    MessageDigest all = MessageDigest.getInstance("SHA-256");
    for (int i = 0; i < n; i++) {
      byte[] b = new byte[size];
      rnd.nextBytes(b);
      all.update(b);
      child.setByteArray("b" + i, ByteArray.byteArray(b));
      child.setString("m" + i, "{\"i\":" + i + ",\"len\":" + size + "}");
    }
    long writeMs = (System.nanoTime() - t0) / 1_000_000;
    String digest = HexFormat.of().formatHex(all.digest());
    root.setString("spike." + set + ".digest", digest);
    root.setInteger("spike." + set + ".n", n);
    long h1 = heap();
    return J.o("set", set, "n", n, "size", size, "totalMiB", (long) n * size / 1048576, "writeMs", writeMs,
        "heapDeltaMiB", (h1 - h0) / 1048576, "digest", digest);
  }

  String persistRead(String set) throws Exception {
    PersistedObject root = api.persistence().extensionData();
    PersistedObject child = root.getChildObject("spike." + set);
    if (child == null) return J.o("set", set, "present", false);
    Integer n = root.getInteger("spike." + set + ".n");
    long h0 = heap();
    long t0 = System.nanoTime();
    MessageDigest all = MessageDigest.getInstance("SHA-256");
    int missing = 0;
    for (int i = 0; i < (n == null ? 0 : n); i++) {
      ByteArray b = child.getByteArray("b" + i);
      if (b == null) { missing++; continue; }
      all.update(b.getBytes());
    }
    long readMs = (System.nanoTime() - t0) / 1_000_000;
    long t1 = System.nanoTime();
    int keys = child.byteArrayKeys().size();
    long keysMs = (System.nanoTime() - t1) / 1_000_000;
    String digest = HexFormat.of().formatHex(all.digest());
    return J.o("set", set, "present", true, "n", n, "keys", keys, "keysMs", keysMs, "missing", missing,
        "readMs", readMs, "heapDeltaMiB", (heap() - h0) / 1048576, "digestOk", digest.equals(root.getString("spike." + set + ".digest")));
  }

  String historyStats() {
    long h0 = heap();
    long t0 = System.nanoTime();
    List<ProxyHttpRequestResponse> all = api.proxy().history();
    long ms = (System.nanoTime() - t0) / 1_000_000;
    long h1 = heap();
    long t1 = System.nanoTime();
    int filtered = api.proxy().history(e -> e.host().equals("127.0.0.1")).size();
    long fms = (System.nanoTime() - t1) / 1_000_000;
    int size = all.size();
    long bytes = 0;
    long t2 = System.nanoTime();
    for (var e : all) if (e.hasResponse()) bytes += e.originalResponse().body().length();
    long bms = (System.nanoTime() - t2) / 1_000_000;
    return J.o("entries", size, "historyMs", ms, "heapDeltaMiB", (h1 - h0) / 1048576, "filteredEntries", filtered,
        "filterMs", fms, "bodyBytes", bytes, "bodyIterateMs", bms);
  }

  String historyInspect(String prefix) {
    StringBuilder sb = new StringBuilder("[");
    for (var e : api.proxy().history()) {
      String id = e.request().headerValue("X-Spike-Id");
      if (id == null || !id.startsWith(prefix)) continue;
      HttpRequest fin = e.finalRequest();
      if (sb.length() > 1) sb.append(',');
      sb.append(J.o("spikeId", id, "historyId", e.id(), "requestSvc", svc(e.request().httpService()),
          "entrySvc", svc(e.httpService()), "finalSvc", fin == null ? null : svc(fin.httpService()),
          "finalHost", fin == null ? null : fin.headerValue("Host"), "finalPath", fin == null ? null : fin.path(),
          "edited", e.edited(), "hasResponse", e.hasResponse(),
          "status", e.hasResponse() ? (int) e.response().statusCode() : null,
          "origStatus", e.hasResponse() && e.originalResponse() != null ? (int) e.originalResponse().statusCode() : null,
          "notes", e.annotations().notes()));
    }
    return sb.append(']').toString();
  }

  String extSend(String scenario) {
    HttpRequest req = HttpRequest.httpRequestFromUrl("http://ext-target.invalid/ext")
        .withHeader("X-Spike-Scenario", scenario).withHeader("X-Spike-Id", "ext-" + scenario);
    var rr = api.http().sendRequest(req);
    return J.o("scenario", scenario, "hasResponse", rr.hasResponse(),
        "status", rr.hasResponse() ? (int) rr.response().statusCode() : null,
        "body", rr.hasResponse() ? rr.response().bodyToString() : null);
  }

  String repeaterPrepare() {
    for (String s : List.of("spoof", "route-http-host")) {
      HttpRequest req = HttpRequest.httpRequestFromUrl("http://repeater-target.invalid/rep")
          .withHeader("X-Spike-Scenario", s).withHeader("X-Spike-Id", "rep-" + s);
      api.repeater().sendToRepeater(req, "spike " + s);
    }
    return J.o("prepared", 2);
  }

  /** Minimal JSON object writer for the spike (keys/values: String, Number, Boolean, null, raw JSON array). */
  static final class J {
    static String o(Object... kv) {
      StringBuilder sb = new StringBuilder("{");
      for (int i = 0; i < kv.length; i += 2) {
        if (i > 0) sb.append(',');
        sb.append(q(String.valueOf(kv[i]))).append(':');
        Object v = kv[i + 1];
        sb.append(v == null ? "null" : v instanceof Number || v instanceof Boolean ? v.toString() : q(v.toString()));
      }
      return sb.append('}').toString();
    }

    static String q(String s) {
      StringBuilder sb = new StringBuilder("\"");
      for (char c : s.toCharArray()) {
        if (c == '"' || c == '\\') sb.append('\\').append(c);
        else if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
        else sb.append(c);
      }
      return sb.append('"').toString();
    }
  }
}
