package ctwspike;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** Tiny HTTP/1.1 test origin for the spike: logs what actually arrives (Host, path, SNI). */
final class Origin implements Closeable {
  record Hit(String origin, String sni, String method, String target, Map<String, String> headers) {}

  final String name;
  final List<Hit> hits = new CopyOnWriteArrayList<>();
  private final ServerSocket server;
  private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
    Thread t = new Thread(r, "origin");
    t.setDaemon(true);
    return t;
  });

  Origin(String name, int port, SSLContext tls) throws IOException {
    this.name = name;
    server = tls == null ? new ServerSocket() : tls.getServerSocketFactory().createServerSocket();
    server.setReuseAddress(true);
    server.bind(new InetSocketAddress("127.0.0.1", port));
    pool.submit(this::acceptLoop);
  }

  static SSLContext tls(File keystore, char[] pass) throws Exception {
    KeyStore ks = KeyStore.getInstance("PKCS12");
    try (var in = new FileInputStream(keystore)) {
      ks.load(in, pass);
    }
    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    kmf.init(ks, pass);
    SSLContext ctx = SSLContext.getInstance("TLS");
    ctx.init(kmf.getKeyManagers(), null, null);
    return ctx;
  }

  private void acceptLoop() {
    while (!server.isClosed()) {
      try {
        Socket s = server.accept();
        pool.submit(() -> serve(s));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void serve(Socket s) {
    try (s) {
      s.setSoTimeout(30_000);
      String sni = null;
      if (s instanceof SSLSocket ssl) {
        ssl.startHandshake();
        if (ssl.getSession() instanceof ExtendedSSLSession ex)
          for (SNIServerName n : ex.getRequestedServerNames())
            if (n instanceof SNIHostName h) sni = h.getAsciiName();
      }
      InputStream in = new BufferedInputStream(s.getInputStream());
      OutputStream out = s.getOutputStream();
      while (true) {
        String head = readHead(in);
        if (head == null) return;
        String[] lines = head.split("\r\n");
        String[] rl = lines[0].split(" ");
        Map<String, String> h = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
          int c = lines[i].indexOf(':');
          if (c > 0) h.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
        }
        int len = Integer.parseInt(h.getOrDefault("content-length", "0"));
        in.readNBytes(len);
        hits.add(new Hit(name, sni, rl[0], rl[1], h));
        String target = rl[1];
        if (target.endsWith("/ws") && "websocket".equalsIgnoreCase(h.get("upgrade"))) {
          websocket(h, in, out);
          return;
        }
        if (target.endsWith("/stream")) {
          stream(out);
          continue;
        }
        String body = "{\"origin\":\"" + name + "\",\"target\":" + SpikeExtension.J.q(target)
            + ",\"host\":" + SpikeExtension.J.q(String.valueOf(h.get("host"))) + ",\"sni\":" + SpikeExtension.J.q(String.valueOf(sni)) + "}";
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.write(b);
        out.flush();
      }
    } catch (Exception ignored) {
    }
  }

  private static void stream(OutputStream out) throws Exception {
    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
    out.flush();
    for (int i = 0; i < 3; i++) {
      byte[] c = ("data: " + i + "\n\n").getBytes(StandardCharsets.UTF_8);
      out.write((Integer.toHexString(c.length) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
      out.write(c);
      out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
      Thread.sleep(1000);
    }
    out.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
    out.flush();
  }

  private static void websocket(Map<String, String> h, InputStream in, OutputStream out) throws Exception {
    String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
        (h.get("sec-websocket-key") + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.ISO_8859_1)));
    out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
    out.flush();
    String msg = Ws.readText(in);
    Ws.writeText(out, "echo:" + msg, false);
  }

  static String readHead(InputStream in) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    int state = 0;
    while (true) {
      int c = in.read();
      if (c < 0) return b.size() == 0 ? null : b.toString(StandardCharsets.ISO_8859_1);
      b.write(c);
      state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
      if (state == 4) {
        String s = b.toString(StandardCharsets.ISO_8859_1);
        return s.substring(0, s.length() - 4);
      }
    }
  }

  @Override
  public void close() throws IOException {
    server.close();
    pool.shutdownNow();
  }

  /** Minimal single-frame WebSocket text helpers. */
  static final class Ws {
    static void writeText(OutputStream out, String text, boolean mask) throws IOException {
      byte[] p = text.getBytes(StandardCharsets.UTF_8);
      out.write(0x81);
      out.write((mask ? 0x80 : 0) | p.length);
      if (mask) {
        byte[] k = {1, 2, 3, 4};
        out.write(k);
        for (int i = 0; i < p.length; i++) p[i] ^= k[i % 4];
      }
      out.write(p);
      out.flush();
    }

    static String readText(InputStream in) throws IOException {
      in.read();
      int b = in.read();
      int len = b & 0x7f;
      byte[] k = (b & 0x80) != 0 ? in.readNBytes(4) : null;
      byte[] p = in.readNBytes(len);
      if (k != null) for (int i = 0; i < p.length; i++) p[i] ^= k[i % 4];
      return new String(p, StandardCharsets.UTF_8);
    }
  }
}
