package changetheworld;

import static changetheworld.ReplayStoreTest.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayBundleTest {
  @TempDir Path dir;
  private final ReplayStoreTest base = new ReplayStoreTest();

  @BeforeEach
  void installFactory() {
    base.installFactory();
  }

  @AfterEach
  void restoreFactory() {
    base.restoreFactory();
  }

  static String sha(String s) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.ISO_8859_1)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static final String COOKIE =
      "HTTP/1.1 200 OK\r\nSet-Cookie: s=1\r\nContent-Type: text/plain\r\nset-cookie : t=2\r\n\r\nSet-Cookie: body";

  @Test
  void exportImportRoundtripAndRedaction() throws IOException {
    ReplayStore src = new ReplayStore(fake(), 1 << 20);
    src.create("a");
    Replay.Exchange ok = src.add("a", draft("/ok", OK));
    Replay.Exchange ck = src.add("a", draft("/ck", COOKIE));
    Path zip = dir.resolve("a.zip");
    assertEquals(2, ReplayBundle.export(src, src.exchanges("a"), zip, false));

    ReplayStore dst = new ReplayStore(fake(), 1 << 20);
    assertEquals(2, ReplayBundle.importInto(dst, "b", zip));
    Map<String, Replay.Exchange> got = byPath(dst.exchanges("b"));
    assertEquals(Set.of("/ok", "/ck"), got.keySet());
    assertEquals(Replay.key(ok), Replay.key(got.get("/ok")));
    assertEquals(ck.recordedAt(), got.get("/ck").recordedAt());
    assertEquals(ck.responseHash(), got.get("/ck").responseHash());
    assertArrayEquals(COOKIE.getBytes(StandardCharsets.ISO_8859_1), dst.response(ck.responseHash()));

    assertEquals(2, ReplayBundle.export(src, src.exchanges("a"), zip, true)); // overwrites
    ReplayStore red = new ReplayStore(fake(), 1 << 20);
    assertEquals(2, ReplayBundle.importInto(red, "r", zip));
    Replay.Exchange r = byPath(red.exchanges("r")).get("/ck");
    String raw = new String(red.response(r.responseHash()), StandardCharsets.ISO_8859_1);
    assertEquals("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\nSet-Cookie: body", raw);
    assertEquals(sha(raw), r.responseHash());
    assertEquals(raw.length(), r.size());
    try (var files = Files.list(dir)) {
      assertEquals(List.of(zip), files.toList()); // no temp file left behind
    }
  }

  @Test
  void importSkipsMissingResponsesAndReportsQuota() throws IOException {
    ReplayStore src = new ReplayStore(fake(), 1 << 20);
    src.create("a");
    Replay.Exchange ok = src.add("a", draft("/ok", OK));
    Replay.Exchange gone = src.add("a", draft("/gone", COOKIE));
    String manifest = manifest(List.of(ok, gone));
    Path zip = zip(Map.of("manifest.json", manifest, "responses/" + sha(OK), OK));
    ReplayStore dst = new ReplayStore(fake(), 1 << 20);
    assertEquals(1, ReplayBundle.importInto(dst, "b", zip));

    ReplayStore tiny = new ReplayStore(fake(), 10);
    var q = assertThrows(Replay.QuotaExceeded.class, () -> ReplayBundle.importInto(tiny, "b", zip));
    assertTrue(q.getMessage().contains("imported 0"));
  }

  @Test
  void rejectsUnsafeOrInvalidBundles() throws IOException {
    String m = manifest(List.of());
    ReplayStore store = new ReplayStore(fake(), 1 << 20);
    for (String bad : List.of("../evil", "/abs", "responses/../x", "other.txt", "responses/ABC"))
      assertThrows(IllegalArgumentException.class,
          () -> ReplayBundle.importInto(store, "c", zip(Map.of("manifest.json", m, bad, "x"))), bad);
    for (String bad : List.of("{", "[]", "{\"format\":\"x\",\"version\":1,\"exchanges\":[]}",
        "{\"format\":\"ctw-collection\",\"version\":2,\"exchanges\":[]}",
        "{\"format\":\"ctw-collection\",\"version\":1,\"exchanges\":[{\"id\":\"x\"}]}"))
      assertThrows(IllegalArgumentException.class,
          () -> ReplayBundle.importInto(store, "c", zip(Map.of("manifest.json", bad))), bad);
    assertThrows(IllegalArgumentException.class,
        () -> ReplayBundle.importInto(store, "c", zip(Map.of("responses/" + sha(OK), OK))));
    String big = "x".repeat(ReplayStore.MAX_RESPONSE + 1);
    assertThrows(IllegalArgumentException.class,
        () -> ReplayBundle.importInto(store, "c", zip(Map.of("manifest.json", big))));
    assertEquals(List.of(), store.collections()); // nothing created on rejection
  }

  private static Map<String, Replay.Exchange> byPath(List<Replay.Exchange> list) {
    Map<String, Replay.Exchange> m = new HashMap<>();
    list.forEach(e -> m.put(e.path(), e));
    return m;
  }

  private static String manifest(List<Replay.Exchange> list) {
    return "{\"format\":\"ctw-collection\",\"version\":1,\"exchanges\":"
        + new com.google.gson.Gson().toJson(list) + "}";
  }

  private Path zip(Map<String, String> entries) throws IOException {
    Path p = Files.createTempFile(dir, "t", ".zip");
    try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(p))) {
      for (var e : entries.entrySet()) {
        out.putNextEntry(new ZipEntry(e.getKey()));
        out.write(e.getValue().getBytes(StandardCharsets.ISO_8859_1));
        out.closeEntry();
      }
    }
    return p;
  }
}
