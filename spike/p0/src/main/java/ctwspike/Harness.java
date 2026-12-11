package ctwspike;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/**
 * Drives the P0 spike through a running Burp proxy. Usage:
 *   java -cp ctw-spike.jar ctwspike.Harness <main|persist-write|persist-read> <outDir> [proxyPort] [set]
 * Writes results to outDir/harness-<phase>.jsonl. Evidence is raw; verdicts are judged in the report.
 */
public final class Harness {
  static final int B = 18081, C = 18443, D = 18082;
  static int proxyPort = 8080;
  static Path out;
  static final List<String> results = new ArrayList<>();

  public static void main(String[] a) throws Exception {
    System.setProperty("jdk.internal.httpclient.disableHostnameVerification", "true");
    System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
    String phase = a[0];
    out = Path.of(a[1]);
    if (a.length > 2) proxyPort = Integer.parseInt(a[2]);
    switch (phase) {
      case "main" -> mainPhase();
      case "persist-write" -> record("A9-write-" + a[3], "persist", control("GET", "/persist-write?set=" + a[3] + "&n=" + a[4] + "&size=" + a[5], null));
      case "persist-read" -> record("A9-read-" + a[3], "persist", control("GET", "/persist-read?set=" + a[3], null));
      case "shutdown" -> record("shutdown", "", control("GET", "/shutdown", null));
      default -> throw new IllegalArgumentException(phase);
    }
    Files.write(out.resolve("harness-" + phase + (a.length > 3 ? "-" + a[3] : "") + ".jsonl"), results);
    results.forEach(System.out::println);
    System.exit(0);
  }

  static void mainPhase() throws Exception {
    File ks = out.resolve("origin.p12").toFile();
    if (!ks.exists()) {
      new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "o",
          "-keyalg", "RSA", "-keysize", "2048", "-validity", "30", "-storetype", "PKCS12", "-keystore", ks.getPath(),
          "-storepass", "spikepass", "-dname", "CN=sni-target.test", "-ext", "SAN=dns:sni-target.test")
          .inheritIO().start().waitFor();
    }
    try (Origin b = new Origin("B", B, null);
        Origin c = new Origin("C", C, Origin.tls(ks, "spikepass".toCharArray()));
        Origin d = new Origin("D-upstream-proxy", D, null)) {
      StringBuilder ovr = new StringBuilder();
      for (String h : List.of("resolve-me.test", "sni-target.test", "prod-a.invalid", "prod-b.invalid", "prod-tls.invalid",
          "prod-x.invalid", "prod-p.invalid", "prod-r.invalid", "prod-u.invalid", "h2-routed.invalid", "h2-spoof.invalid",
          "ws-routed.invalid", "offline-ovr.invalid", "offline-ovr-tls.invalid", "ext-target.invalid"))
        ovr.append("{\"enabled\":true,\"hostname\":\"").append(h).append("\",\"ip_address\":\"127.0.0.1\"},");
      ovr.append("{\"enabled\":true,\"hostname\":\"blackhole.invalid\",\"ip_address\":\"10.255.255.1\"}");
      String opts = """
          {"project_options":{"dns":{"hostname_resolution":[%s],"lookup_policy":"use_system_default"},
           "connections":{"upstream_proxy":{"use_user_options":false,"servers":[
             {"enabled":true,"destination_host":"via-upstream.test","proxy_host":"127.0.0.1","proxy_port":%d,"authentication_type":"none"}]}}},
           "proxy":{"match_replace_rules":[{"category":"literal","comment":"spike","enabled":true,"rule_type":"request_header",
             "string_match":"","string_replace":"X-MR: added"}]}}""".formatted(ovr, D);
      record("setup-options", "config", control("POST", "/options-import", opts));

      timed("A6a-http-spoof-unresolvable", "A6", "spoof", "http://offline.invalid/a6", HttpClient.Version.HTTP_1_1);
      timed("A6a2-https-spoof-unresolvable", "A6", "spoof", "https://offline-tls.invalid/a6s", HttpClient.Version.HTTP_1_1);
      timed("A6b-http-spoof-override-closed-port", "A6", "spoof", "http://offline-ovr.invalid:9/a6b", HttpClient.Version.HTTP_1_1);
      timed("A6c-https-spoof-override-closed-port", "A6", "spoof", "https://offline-ovr-tls.invalid:9/a6c", HttpClient.Version.HTTP_1_1);
      timed("A6d-http-spoof-override-blackhole", "A6", "spoof", "http://blackhole.invalid/a6d", HttpClient.Version.HTTP_1_1);
      timed("A6e-https-spoof-override-blackhole", "A6", "spoof", "https://blackhole.invalid/a6e", HttpClient.Version.HTTP_1_1);
      timed("A1a-route-keep-host", "A1", "route-http", "http://prod-a.invalid/a1a", HttpClient.Version.HTTP_1_1);
      timed("A1b-route-set-host", "A1", "route-http-host", "http://prod-b.invalid/a1b", HttpClient.Version.HTTP_1_1);
      timed("A1c-https-to-http", "A1", "route-http-host", "https://prod-tls.invalid/a1c", HttpClient.Version.HTTP_1_1);
      timed("A1d-route-tls-sni", "A1", "route-tls-sni", "http://prod-x.invalid/a1d", HttpClient.Version.HTTP_1_1);
      timed("A1e-route-path", "A1", "route-path", "http://prod-p.invalid/a1e", HttpClient.Version.HTTP_1_1);
      timed("A2a-route-hostname-override", "A2", "route-resolve", "http://prod-r.invalid/a2a", HttpClient.Version.HTTP_1_1);
      timed("A2b-route-upstream-proxy", "A2", "route-upstream", "http://prod-u.invalid/a2b", HttpClient.Version.HTTP_1_1);
      timed("A3-h2-client-routed-h1", "A3", "route-http-host", "https://h2-routed.invalid/a3", HttpClient.Version.HTTP_2);
      timed("A3s-h2-client-spoof", "A3", "spoof", "https://h2-spoof.invalid/a3s", HttpClient.Version.HTTP_2);
      timed("A5-match-replace-order", "A5", null, "http://127.0.0.1:" + B + "/a5", HttpClient.Version.HTTP_1_1);

      record("A7-extensions-route", "A7", control("GET", "/ext-send?scenario=route-http-host", null));
      record("A7-extensions-spoof", "A7", control("GET", "/ext-send?scenario=spoof", null));

      record("A8a-ws-direct", "A8", ws("http://127.0.0.1:" + B + "/ws", null, "a8a"));
      record("A8b-ws-routed", "A8", ws("http://ws-routed.invalid/ws", "route-http-host", "a8b"));
      record("A8c-stream-direct-no-proxy", "A8", stream(false));
      record("A8d-stream-via-burp", "A8", stream(true));

      Thread.sleep(1500);
      record("A4-history-inspect", "A4", control("GET", "/history-inspect?prefix=", null));

      for (Origin o : List.of(b, c, d))
        for (Origin.Hit h : o.hits)
          record("origin-hit", "evidence", SpikeExtension.J.o("origin", h.origin(), "sni", h.sni(), "method", h.method(),
              "target", h.target(), "host", h.headers().get("host"), "spikeId", h.headers().get("x-spike-id"),
              "mr", h.headers().get("x-mr"), "scenarioHeaderLeaked", h.headers().get("x-spike-scenario")));

      bulk(2000);
      record("A10-history-stats", "A10", control("GET", "/history-stats", null));
      record("A9-write-mem", "A9", control("GET", "/persist-write?set=MEM&n=2000&size=32768", null));
      record("A9-read-mem", "A9", control("GET", "/persist-read?set=MEM", null));
    }
  }

  static HttpClient client(HttpClient.Version v, boolean viaProxy) throws Exception {
    SSLContext trustAll = SSLContext.getInstance("TLS");
    trustAll.init(null, new TrustManager[] {new X509TrustManager() {
      public void checkClientTrusted(X509Certificate[] c, String s) {}
      public void checkServerTrusted(X509Certificate[] c, String s) {}
      public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }}, null);
    var bld = HttpClient.newBuilder().version(v).sslContext(trustAll).connectTimeout(Duration.ofSeconds(10));
    if (viaProxy) bld.proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", proxyPort)));
    return bld.build();
  }

  static void timed(String id, String assumption, String scenario, String url, HttpClient.Version v) {
    String spikeId = id;
    long t0 = System.nanoTime();
    try {
      var rb = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("X-Spike-Id", spikeId);
      if (scenario != null) rb.header("X-Spike-Scenario", scenario);
      HttpResponse<String> r = client(v, true).send(rb.build(), HttpResponse.BodyHandlers.ofString());
      record(id, assumption, SpikeExtension.J.o("status", r.statusCode(), "clientVersion", r.version().name(),
          "ms", (System.nanoTime() - t0) / 1_000_000, "body", trim(r.body())));
    } catch (Exception e) {
      record(id, assumption, SpikeExtension.J.o("error", e.toString(), "ms", (System.nanoTime() - t0) / 1_000_000));
    }
  }

  static String control(String method, String path, String body) {
    try {
      var rb = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + B + "/__spike" + path)).timeout(Duration.ofSeconds(300));
      rb.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
      if (body != null) rb.header("Content-Type", "application/json");
      return client(HttpClient.Version.HTTP_1_1, true).send(rb.build(), HttpResponse.BodyHandlers.ofString()).body();
    } catch (Exception e) {
      return SpikeExtension.J.o("error", e.toString());
    }
  }

  static String ws(String url, String scenario, String spikeId) {
    URI u = URI.create(url);
    try (Socket s = new Socket("127.0.0.1", proxyPort)) {
      s.setSoTimeout(10_000);
      String req = "GET " + url + " HTTP/1.1\r\nHost: " + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "")
          + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\nX-Spike-Id: "
          + spikeId + "\r\n" + (scenario == null ? "" : "X-Spike-Scenario: " + scenario + "\r\n") + "\r\n";
      OutputStream o = s.getOutputStream();
      o.write(req.getBytes(StandardCharsets.ISO_8859_1));
      o.flush();
      InputStream in = new BufferedInputStream(s.getInputStream());
      String head = Origin.readHead(in);
      String status = head == null ? null : head.split("\r\n")[0];
      String echo = null;
      if (status != null && status.contains(" 101 ")) {
        Origin.Ws.writeText(o, "hi", true);
        echo = Origin.Ws.readText(in);
      }
      return SpikeExtension.J.o("status", status, "echo", echo);
    } catch (Exception e) {
      return SpikeExtension.J.o("error", e.toString());
    }
  }

  static String stream(boolean viaProxy) {
    try {
      long t0 = System.nanoTime();
      var r = client(HttpClient.Version.HTTP_1_1, viaProxy).send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + B + "/stream")).header("X-Spike-Id", viaProxy ? "a8d" : "a8c").build(),
          HttpResponse.BodyHandlers.ofInputStream());
      long headers = (System.nanoTime() - t0) / 1_000_000;
      InputStream in = r.body();
      in.read();
      long first = (System.nanoTime() - t0) / 1_000_000;
      in.readAllBytes();
      long total = (System.nanoTime() - t0) / 1_000_000;
      return SpikeExtension.J.o("status", r.statusCode(), "headersMs", headers, "firstByteMs", first, "totalMs", total);
    } catch (Exception e) {
      return SpikeExtension.J.o("error", e.toString());
    }
  }

  static void bulk(int n) throws Exception {
    HttpClient c = client(HttpClient.Version.HTTP_1_1, true);
    ExecutorService pool = Executors.newFixedThreadPool(16);
    long t0 = System.nanoTime();
    List<Future<Integer>> fs = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      int k = i;
      fs.add(pool.submit(() -> c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + B + "/small?i=" + k)).build(),
          HttpResponse.BodyHandlers.discarding()).statusCode()));
    }
    int ok = 0;
    for (var f : fs) try { if (f.get() == 200) ok++; } catch (Exception ignored) {}
    pool.shutdown();
    record("A10-bulk-send", "A10", SpikeExtension.J.o("sent", n, "ok", ok, "ms", (System.nanoTime() - t0) / 1_000_000));
  }

  static String trim(String s) {
    return s == null ? null : s.length() > 400 ? s.substring(0, 400) + "…" : s;
  }

  static void record(String id, String assumption, String evidenceJson) {
    results.add("{\"id\":" + SpikeExtension.J.q(id) + ",\"assumption\":" + SpikeExtension.J.q(assumption) + ",\"evidence\":"
        + (evidenceJson.startsWith("{") || evidenceJson.startsWith("[") ? evidenceJson : SpikeExtension.J.q(evidenceJson)) + "}");
  }
}
