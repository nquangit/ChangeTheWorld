package changetheworld;

import burp.api.montoya.http.message.responses.HttpResponse;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Context-menu extraction only; no decompression is needed to replace a response. */
public final class BodyDecoder {
  private BodyDecoder() {}

  public static byte[] decode(HttpResponse response) throws IOException {
    var body = response.body();
    if (body.length() > Content.MAX_BODY) throw new IOException("Response body exceeds 16 MiB");
    return decode(body.getBytes(), response.headerValue("Content-Encoding"));
  }

  /** Decodes a body with the given Content-Encoding header value (null = none). */
  public static byte[] decode(byte[] bytes, String contentEncoding) throws IOException {
    String encoding =
        Objects.requireNonNullElse(contentEncoding, "").trim().toLowerCase(Locale.ROOT);
    if (encoding.isEmpty() || encoding.equals("identity")) return bytes;
    // Montoya exposes wire bytes; accept only encodings supported by the JDK.
    try (InputStream in =
        switch (encoding) {
          case "gzip", "x-gzip" -> new GZIPInputStream(new ByteArrayInputStream(bytes));
          case "deflate" -> new InflaterInputStream(new ByteArrayInputStream(bytes));
          default ->
              throw new IOException(
                  "Cannot export encoded "
                      + encoding.replaceAll("[^a-z0-9,-]", "")
                      + " body. Capture an uncompressed response instead.");
        }) {
      byte[] decoded = in.readNBytes(Content.MAX_BODY + 1);
      if (decoded.length > Content.MAX_BODY) throw new IOException("Decoded body exceeds 16 MiB");
      return decoded;
    }
  }
}
