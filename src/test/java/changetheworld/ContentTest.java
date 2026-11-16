package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.responses.HttpResponse;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ContentTest {
  @TempDir Path temp;

  @Test
  void unreadableFile() throws Exception {
    Path p = temp.resolve("private");
    Files.writeString(p, "private");
    Assumptions.assumeTrue(
        Files.getFileStore(p).supportsFileAttributeView("posix"),
        "POSIX permissions unavailable on this filesystem");
    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("---------"));
    try {
      Assumptions.assumeFalse(Files.isReadable(p), "Host privileges bypass file permissions");
      assertThrows(IOException.class, () -> Content.readFile(p, 100));
    } finally {
      Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
    }
  }

  @Test
  void rawReplacementAndCache() throws Exception {
    Rule a = CoreTest.rule();
    Rule raw =
        new Rule(
            a.id(),
            true,
            a.name(),
            a.protocol(),
            a.host(),
            a.port(),
            a.method(),
            a.path(),
            true,
            a.mode(),
            Rule.OverrideType.RAW_HTTP_RESPONSE,
            "HTTP/1.1 201 Created\r\n"
                + "Content-Type: text/plain\r\n"
                + "Content-Length: 999\r\n"
                + "Cache-Control: public\r\n\r\n"
                + "new",
            "",
            "application/json",
            true);
    var result =
        Content.replace(
            raw,
            new Rule.Request("https", "example.test", 443, "GET", "/"),
            CoreTest.response(200));
    assertEquals(201, result.status());
    assertTrue(result.headers().contains(new Content.Header("Content-Length", "3")));
    assertTrue(result.headers().contains(new Content.Header("Content-Type", "application/json")));
    assertTrue(
        result
            .headers()
            .contains(new Content.Header("Cache-Control", "no-store, no-cache, must-revalidate")));
    assertFalse(result.headers().contains(new Content.Header("Cache-Control", "public")));
  }

  @Test
  void hopByHopAndDuplicateLengthRemoval() throws Exception {
    var original =
        new Content.Response(
            200,
            "OK",
            List.of(
                new Content.Header("Connection", "X-Hop, Keep-Alive"),
                new Content.Header("X-Hop", "bad"),
                new Content.Header("content-length", "12"),
                new Content.Header("Content-Length", "123"),
                new Content.Header("Keep-Alive", "timeout=1")),
            new byte[0]);
    var result =
        Content.replace(
            CoreTest.rule(), new Rule.Request("https", "example.test", 443, "GET", "/"), original);
    assertEquals(List.of(new Content.Header("Content-Length", "6")), result.headers());
  }

  @Test
  void raw204OmitsLengthAndUtf8CharsetIsCorrect() throws Exception {
    Rule a = CoreTest.rule();
    Rule raw =
        new Rule(
            a.id(),
            true,
            a.name(),
            a.protocol(),
            a.host(),
            a.port(),
            a.method(),
            a.path(),
            true,
            a.mode(),
            Rule.OverrideType.RAW_HTTP_RESPONSE,
            "HTTP/1.1 204 No Content\r\n\r\n",
            "",
            "",
            false);
    var out =
        Content.replace(
            raw,
            new Rule.Request("https", "example.test", 443, "GET", "/"),
            CoreTest.response(200));
    assertFalse(out.headers().stream().anyMatch(h -> h.name().equalsIgnoreCase("Content-Length")));
    var original =
        new Content.Response(
            200,
            "OK",
            List.of(new Content.Header("Content-Type", "text/plain; charset=iso-8859-1")),
            new byte[0]);
    assertTrue(
        Content.replace(a, new Rule.Request("https", "example.test", 443, "GET", "/"), original)
            .headers()
            .contains(new Content.Header("Content-Type", "text/plain; charset=utf-8")));
  }

  @Test
  void lfHeadersKeepCrlfBody() {
    assertArrayEquals(
        "a\r\n\r\nb".getBytes(), Content.parseRaw("HTTP/1.1 200 OK\nX: y\n\na\r\n\r\nb").body());
  }

  @Test
  void responseBodyIsDefensive() {
    byte[] data = {1, 2};
    var r = new Content.Response(200, "OK", List.of(), data);
    data[0] = 9;
    byte[] copy = r.body();
    copy[0] = 8;
    assertEquals(1, r.body()[0]);
  }

  @Test
  void decompressGzipAndRejectBrotli() throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (var gzip = new GZIPOutputStream(bytes)) {
      gzip.write("updated JS".getBytes());
    }
    HttpResponse response = mock(HttpResponse.class);
    ByteArray body = mock(ByteArray.class);
    when(response.body()).thenReturn(body);
    when(body.length()).thenReturn(bytes.size());
    when(body.getBytes()).thenReturn(bytes.toByteArray());
    when(response.headerValue("Content-Encoding")).thenReturn("gzip");
    assertEquals("updated JS", new String(BodyDecoder.decode(response)));
    when(response.headerValue("Content-Encoding")).thenReturn("br");
    assertThrows(IOException.class, () -> BodyDecoder.decode(response));
  }
}
