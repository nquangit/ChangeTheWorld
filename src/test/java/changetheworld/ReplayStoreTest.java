package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import burp.api.montoya.persistence.PersistedObject;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReplayStoreTest {
  private MontoyaObjectFactory previous;
  private PersistedObject root;

  /** In-memory PersistedObject: getX/setX/deleteX/xKeys backed by one map per value type. */
  static PersistedObject fake() {
    Map<String, Map<String, Object>> maps = new HashMap<>();
    return mock(
        PersistedObject.class,
        inv -> {
          String m = inv.getMethod().getName();
          if (m.endsWith("Keys"))
            return new HashSet<>(maps.getOrDefault(m.substring(0, m.length() - 4), Map.of()).keySet());
          String type = m.replaceFirst("^(get|set|delete)", "");
          type = Character.toLowerCase(type.charAt(0)) + type.substring(1);
          Map<String, Object> map = maps.computeIfAbsent(type, t -> new HashMap<>());
          if (m.startsWith("get")) return map.get((String) inv.getArgument(0));
          if (m.startsWith("set")) map.put(inv.getArgument(0), inv.getArgument(1));
          else if (m.startsWith("delete")) map.remove((String) inv.getArgument(0));
          return null;
        });
  }

  @BeforeEach
  void installFactory() {
    previous = ObjectFactoryLocator.FACTORY;
    MontoyaObjectFactory factory = mock(MontoyaObjectFactory.class);
    when(factory.persistedObject()).thenAnswer(i -> fake());
    when(factory.byteArray(any(byte[].class)))
        .thenAnswer(
            i -> {
              byte[] b = ((byte[]) i.getArgument(0)).clone();
              ByteArray a = mock(ByteArray.class);
              when(a.getBytes()).thenAnswer(x -> b.clone());
              when(a.length()).thenReturn(b.length);
              return a;
            });
    ObjectFactoryLocator.FACTORY = factory;
    root = fake();
  }

  @AfterEach
  void restoreFactory() {
    ObjectFactoryLocator.FACTORY = previous;
  }

  static Replay.Draft draft(String path, String response) {
    return new Replay.Draft(
        "GET", "https", "example.com", 443, path, null,
        response.getBytes(StandardCharsets.ISO_8859_1), "test");
  }

  static final String OK =
      "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}";

  @Test
  void addAndReloadRoundtrip() throws Exception {
    ReplayStore store = new ReplayStore(root, 1 << 20);
    store.create("  api  ");
    Replay.Exchange a = store.add("api", draft("/a?x=1", OK));
    Thread.sleep(2);
    Replay.Exchange b = store.add("api", draft("/b", "garbage"));
    assertEquals(200, a.status());
    assertEquals("application/json", a.contentType());
    assertEquals(OK.length(), a.size());
    assertEquals("", a.requestBodyHash());
    assertEquals(0, b.status());
    assertEquals("", b.contentType());

    ReplayStore reloaded = new ReplayStore(root, 1 << 20);
    assertEquals(List.of("api"), reloaded.collections());
    assertEquals(List.of(a, b), reloaded.exchanges("api"));
    assertEquals(store.usedBytes(), reloaded.usedBytes());
    assertArrayEquals(OK.getBytes(StandardCharsets.ISO_8859_1), reloaded.response(a.responseHash()));
    assertNull(reloaded.response("missing"));
  }

  @Test
  void sameResponseInTwoCollectionsIsStoredOnce() {
    ReplayStore store = new ReplayStore(root, 1 << 20);
    store.create("one");
    store.create("two");
    Replay.Exchange a = store.add("one", draft("/a", OK));
    long used = store.usedBytes();
    Replay.Exchange b = store.add("two", draft("/b", OK));
    assertEquals(a.responseHash(), b.responseHash());
    assertEquals(used, store.usedBytes());
    assertEquals(1, root.getChildObject(ReplayStore.KEY).getChildObject("blobs").byteArrayKeys().size());

    store.delete("one");
    assertEquals(used, store.usedBytes()); // still referenced by "two"
    store.delete("two");
    assertEquals(0, store.usedBytes());
    assertNull(store.response(a.responseHash()));
    assertEquals(List.of(), store.collections());
  }

  @Test
  void sameRequestReplacesOlderEntry() {
    ReplayStore store = new ReplayStore(root, 1 << 20);
    store.create("c");
    Replay.Exchange old = store.add("c", draft("/a", OK));
    Replay.Exchange other = store.add("c", draft("/a", OK.replace("{}", "[]")));
    assertEquals(List.of(other), store.exchanges("c"));
    assertNull(store.response(old.responseHash()));
    Replay.Exchange post =
        store.add("c", new Replay.Draft("POST", "https", "example.com", 443, "/a", new byte[] {1}, OK.getBytes(), ""));
    assertEquals(2, store.count("c"));
    assertEquals(64, post.requestBodyHash().length());
    assertEquals(2, new ReplayStore(root, 1 << 20).count("c"));
  }

  @Test
  void removeCollectsUnreferencedBlobs() {
    ReplayStore store = new ReplayStore(root, 1 << 20);
    store.create("c");
    Replay.Exchange a = store.add("c", draft("/a", OK));
    Replay.Exchange b = store.add("c", draft("/b", OK));
    Replay.Exchange c = store.add("c", draft("/c", "HTTP/1.1 404 Not Found\r\n\r\n"));
    store.remove("c", List.of(a.id(), c.id()));
    assertEquals(List.of(b), store.exchanges("c"));
    assertNotNull(store.response(a.responseHash()));
    assertNull(store.response(c.responseHash()));
    store.remove("c", List.of(b.id()));
    assertEquals(0, store.usedBytes());
    assertEquals(0, new ReplayStore(root, 1 << 20).count("c"));
  }

  @Test
  void quotaAndSizeLimits() {
    ReplayStore store = new ReplayStore(root, 40);
    store.create("c");
    assertThrows(Replay.QuotaExceeded.class, () -> store.add("c", draft("/a", OK)));
    assertEquals(0, store.count("c"));
    assertEquals(40, store.quota());
    assertThrows(
        IllegalArgumentException.class,
        () -> store.add("c", new Replay.Draft("GET", "http", "h", 80, "/", null, new byte[ReplayStore.MAX_RESPONSE + 1], "")));
  }

  @Test
  void corruptEntriesAreSkipped() {
    ReplayStore store = new ReplayStore(root, 1 << 20);
    store.create("c");
    Replay.Exchange a = store.add("c", draft("/a", OK));
    PersistedObject data = root.getChildObject(ReplayStore.KEY);
    PersistedObject coll =
        data.getChildObject(data.childObjectKeys().stream().filter(k -> k.startsWith("c.")).findFirst().orElseThrow());
    coll.setString("e.bad", "{not json");
    coll.setString("e.null", "{\"id\":\"null\"}");
    data.setChildObject("c.noname", fake());

    ReplayStore reloaded = new ReplayStore(root, 1 << 20);
    assertEquals(List.of("c"), reloaded.collections());
    assertEquals(List.of(a), reloaded.exchanges("c"));
  }

  @Test
  void renameAndNameValidation() {
    ReplayStore store = new ReplayStore(root, 1 << 20);
    store.create("a");
    store.create("b");
    Replay.Exchange e = store.add("a", draft("/x", OK));
    assertThrows(IllegalArgumentException.class, () -> store.create(" a "));
    assertThrows(IllegalArgumentException.class, () -> store.create(" "));
    assertThrows(IllegalArgumentException.class, () -> store.create("x".repeat(65)));
    assertThrows(IllegalArgumentException.class, () -> store.rename("a", "b"));
    store.rename("a", " renamed ");
    assertEquals(List.of("b", "renamed"), store.collections());
    ReplayStore reloaded = new ReplayStore(root, 1 << 20);
    assertEquals(List.of("b", "renamed"), reloaded.collections());
    assertEquals(List.of(e), reloaded.exchanges("renamed"));
  }
}
