package changetheworld;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class Content {
  public static final int MAX_BODY = 16 * 1024 * 1024;

  private Content() {}

  public record Header(String name, String value) {}

  public record Response(int status, String reason, List<Header> headers, byte[] body) {
    public Response {
      headers = List.copyOf(headers);
      body = body.clone();
    }

    @Override
    public byte[] body() {
      return body.clone();
    }
  }

  public static byte[] readFile(Path path, int limit) throws IOException {
    if (!path.isAbsolute() || !Files.isRegularFile(path) || !Files.isReadable(path))
      throw new IOException("File missing, unreadable or not regular");
    if (Files.size(path) > limit) throw new IOException("File exceeds size limit");
    try (InputStream in = Files.newInputStream(path)) {
      byte[] data = in.readNBytes(limit + 1);
      if (data.length > limit) throw new IOException("File exceeds size limit");
      return data;
    }
  }

  public static Response parseRaw(String text) {
    if (text == null || text.getBytes(StandardCharsets.UTF_8).length > MAX_BODY)
      throw new IllegalArgumentException("Raw response exceeds 16 MiB");
    int crlf = text.indexOf("\r\n\r\n"), lf = text.indexOf("\n\n");
    int boundary = crlf >= 0 && (lf < 0 || crlf < lf) ? crlf : lf;
    int width = boundary == crlf ? 4 : 2;
    if (boundary < 0 || boundary > 65536)
      throw new IllegalArgumentException(
          "Raw response needs status, headers and a blank line (headers <= 64 KiB)");
    String[] lines = text.substring(0, boundary).replace("\r\n", "\n").split("\n", -1);
    if (!lines[0].matches(
        "HTTP/(?:1\\.[01]|2(?:\\.0)?) [1-5][0-9]{2}(?: [^\\r\\n\\x00-\\x1F\\x7F]*)?"))
      throw new IllegalArgumentException("Invalid HTTP status line");
    String[] status = lines[0].split(" ", 3);
    int code = Integer.parseInt(status[1]);
    List<Header> headers = new ArrayList<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      if (colon < 1 || !lines[i].substring(0, colon).matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+"))
        throw new IllegalArgumentException("Invalid HTTP header name");
      String name = lines[i].substring(0, colon), value = lines[i].substring(colon + 1).trim();
      if (value.chars().anyMatch(c -> (c < 32 && c != 9) || c == 127))
        throw new IllegalArgumentException("Invalid HTTP header value");
      if (Set.of("content-encoding", "transfer-encoding").contains(name.toLowerCase(Locale.ROOT)))
        throw new IllegalArgumentException(
            "Raw editor expects an uncompressed, unchunked body; remove encoding headers");
      headers.add(new Header(name, value));
    }
    // Normalize only the header section; preserve the body exactly, including its CRLFs.
    byte[] body = text.substring(boundary + width).getBytes(StandardCharsets.UTF_8);
    if ((code < 200 || code == 204 || code == 205 || code == 304 || code == 206)
        && body.length != 0)
      throw new IllegalArgumentException(
          "Raw responses with this status cannot contain replacement content");
    if (code < 200 || code == 206 || code == 304)
      throw new IllegalArgumentException(
          "Raw 1xx, 206 and 304 responses are unsupported; use a complete 200 response");
    if (headers.stream().anyMatch(h -> h.name.equalsIgnoreCase("Content-Range")))
      throw new IllegalArgumentException("Raw partial-content responses are unsupported");
    return new Response(code, status.length == 3 ? status[2] : "", headers, body);
  }

  public static final Set<String> STALE =
      Set.of(
          "content-length",
          "content-encoding",
          "transfer-encoding",
          "trailer",
          "content-range",
          "accept-ranges",
          "etag",
          "last-modified",
          "content-md5",
          "digest",
          "content-digest",
          "repr-digest",
          "age");

  private static String charset(Rule rule, String value) {
    return rule.type() == Rule.OverrideType.LOCAL_FILE
        ? value
        : value.replaceAll("(?i)(charset\\s*=\\s*)(?:\"[^\"]*\"|[^;\\s]+)", "$1utf-8");
  }

  public static Response replace(Rule rule, Rule.Request request, Response original)
      throws IOException {
    // Conservative policy: body overrides never change HEAD or special-status responses.
    if (request.method().equalsIgnoreCase("HEAD")
        || original.status < 200
        || Set.of(204, 205, 206, 304).contains(original.status))
      throw new IOException("Override skipped: HEAD or bodyless/conditional/partial status");
    Response source;
    if (rule.type() == Rule.OverrideType.RAW_HTTP_RESPONSE) source = parseRaw(rule.content());
    else
      source =
          new Response(
              original.status,
              original.reason,
              original.headers,
              rule.type() == Rule.OverrideType.LOCAL_FILE
                  ? readFile(Path.of(rule.file()), MAX_BODY)
                  : rule.content().getBytes(StandardCharsets.UTF_8));
    List<Header> headers = new ArrayList<>();
    Set<String> connectionTokens = new HashSet<>();
    source.headers.stream()
        .filter(h -> h.name.equalsIgnoreCase("Connection"))
        .forEach(
            h ->
                Arrays.stream(h.value.split(","))
                    .forEach(t -> connectionTokens.add(t.trim().toLowerCase(Locale.ROOT))));
    for (Header h : source.headers) {
      String n = h.name.toLowerCase(Locale.ROOT);
      if (STALE.contains(n)
          || connectionTokens.contains(n)
          || Set.of("connection", "keep-alive", "proxy-connection", "upgrade", "te").contains(n))
        continue;
      if (!rule.contentType().isBlank() && n.equals("content-type")) continue;
      if (rule.noCache() && Set.of("cache-control", "expires", "pragma").contains(n)) continue;
      headers.add(n.equals("content-type") ? new Header(h.name, charset(rule, h.value)) : h);
    }
    if (!rule.contentType().isBlank())
      headers.add(new Header("Content-Type", charset(rule, rule.contentType())));
    if (rule.noCache()) {
      headers.add(new Header("Cache-Control", "no-store, no-cache, must-revalidate"));
      headers.add(new Header("Pragma", "no-cache"));
      headers.add(new Header("Expires", "0"));
    }
    if (source.status != 204)
      headers.add(new Header("Content-Length", Integer.toString(source.body.length)));
    return new Response(source.status, source.reason, headers, source.body);
  }
}
