package changetheworld;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.persistence.PersistedObject;
import com.google.gson.Gson;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Project-persisted recorded exchanges. Layout under the extension data object:
 *
 * <pre>
 * changetheworld.replay.v1        child object
 *   blobs                         child object: byteArray sha256(raw response) -> gzip(raw response)
 *   c.&lt;uuid&gt;                      child object per collection
 *     name                        string: collection name
 *     e.&lt;exchange id&gt;            string: Replay.Exchange JSON
 * </pre>
 *
 * Called from Burp HTTP threads and the background I/O worker, never the EDT.
 */
final class ReplayStore {
  static final String KEY = "changetheworld.replay.v1";
  static final int MAX_RESPONSE = 32 << 20;
  private static final long CACHE_BYTES = 32L << 20;
  private static final Gson GSON = new Gson();

  private record Coll(String key, PersistedObject obj, Map<String, Replay.Exchange> exchanges) {}

  private final PersistedObject data;
  private final PersistedObject blobs;
  private final long quota;
  private final Map<String, Coll> collections = new HashMap<>();
  private final Map<String, Integer> refs = new HashMap<>();
  private final Map<String, Long> blobSizes = new HashMap<>();
  private final LinkedHashMap<String, byte[]> cache = new LinkedHashMap<>(16, 0.75f, true);
  private long used;
  private long cached;

  ReplayStore(PersistedObject root, long quotaBytes) {
    this.quota = quotaBytes;
    this.data = child(root, KEY);
    this.blobs = child(data, "blobs");
    for (String hash : blobs.byteArrayKeys()) {
      ByteArray b = blobs.getByteArray(hash);
      if (b != null) blobSizes.put(hash, (long) b.length());
    }
    for (String key : data.childObjectKeys()) {
      if (!key.startsWith("c.")) continue;
      PersistedObject obj = data.getChildObject(key);
      String name = obj == null ? null : obj.getString("name");
      if (name == null || !validName(name) || collections.containsKey(name)) continue;
      Coll c = new Coll(key, obj, new HashMap<>());
      for (String k : obj.stringKeys()) {
        if (!k.startsWith("e.")) continue;
        try {
          Replay.Exchange e = GSON.fromJson(obj.getString(k), Replay.Exchange.class);
          if (e == null || !k.equals("e." + e.id()) || !blobSizes.containsKey(e.responseHash()))
            continue;
          c.exchanges.put(e.id(), e);
          refs.merge(e.responseHash(), 1, Integer::sum);
        } catch (RuntimeException ignored) {
          // one bad entry never breaks loading
        }
      }
      collections.put(name, c);
    }
    for (String hash : List.copyOf(blobSizes.keySet())) {
      if (refs.containsKey(hash)) used += blobSizes.get(hash);
      else dropBlob(hash);
    }
  }

  synchronized List<String> collections() {
    List<String> names = new ArrayList<>(collections.keySet());
    names.sort(String.CASE_INSENSITIVE_ORDER);
    return names;
  }

  synchronized void create(String name) {
    String n = checkNew(name);
    String key = "c." + UUID.randomUUID();
    PersistedObject obj = child(data, key);
    obj.setString("name", n);
    collections.put(n, new Coll(key, obj, new HashMap<>()));
  }

  synchronized void rename(String from, String to) {
    Coll c = get(from);
    String n = to == null ? "" : to.trim();
    if (n.equals(c.obj.getString("name"))) return;
    n = checkNew(to);
    c.obj.setString("name", n);
    collections.remove(from);
    collections.put(n, c);
  }

  synchronized void delete(String name) {
    Coll c = get(name);
    data.deleteChildObject(c.key);
    collections.remove(name);
    for (Replay.Exchange e : c.exchanges.values()) release(e.responseHash());
  }

  synchronized List<Replay.Exchange> exchanges(String collection) {
    Coll c = collections.get(collection);
    if (c == null) return List.of();
    List<Replay.Exchange> list = new ArrayList<>(c.exchanges.values());
    list.sort(Comparator.comparingLong(Replay.Exchange::recordedAt));
    return list;
  }

  synchronized int count(String collection) {
    Coll c = collections.get(collection);
    return c == null ? 0 : c.exchanges.size();
  }

  synchronized Replay.Exchange add(String collection, Replay.Draft d) {
    if (d.rawResponse().length > MAX_RESPONSE)
      throw new IllegalArgumentException("Response larger than 32 MiB");
    Coll c = get(collection);
    String hash = sha256(d.rawResponse());
    String bodyHash = d.requestBody().length == 0 ? "" : sha256(d.requestBody());
    if (!blobSizes.containsKey(hash)) {
      byte[] gz = gzip(d.rawResponse());
      if (used + gz.length > quota)
        throw new Replay.QuotaExceeded(
            "Replay storage quota exceeded (" + (used + gz.length) + " > " + quota + " bytes)");
      blobs.setByteArray(hash, ByteArray.byteArray(gz));
      blobSizes.put(hash, (long) gz.length);
      used += gz.length;
    }
    String[] head = head(d.rawResponse());
    Replay.Exchange e =
        new Replay.Exchange(
            UUID.randomUUID().toString(),
            d.method(),
            d.scheme(),
            d.host(),
            d.port(),
            d.path(),
            bodyHash,
            status(head[0]),
            head[1],
            d.rawResponse().length,
            hash,
            System.currentTimeMillis(),
            d.source());
    c.obj.setString("e." + e.id(), GSON.toJson(e));
    c.exchanges.put(e.id(), e);
    refs.merge(hash, 1, Integer::sum);
    // newest wins: drop older recordings of the same request in this collection
    for (Replay.Exchange old : List.copyOf(c.exchanges.values())) {
      if (old != e && sameRequest(old, e)) removeEntry(c, old);
    }
    return e;
  }

  synchronized void remove(String collection, Collection<String> ids) {
    Coll c = collections.get(collection);
    if (c == null) return;
    for (String id : ids) {
      Replay.Exchange e = c.exchanges.get(id);
      if (e != null) removeEntry(c, e);
    }
  }

  synchronized byte[] response(String hash) {
    byte[] raw = cache.get(hash);
    if (raw != null) return raw;
    ByteArray b = blobSizes.containsKey(hash) ? blobs.getByteArray(hash) : null;
    if (b == null) return null;
    try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(b.getBytes()))) {
      raw = in.readAllBytes();
    } catch (IOException ex) {
      return null;
    }
    cache.put(hash, raw);
    cached += raw.length;
    for (Iterator<byte[]> it = cache.values().iterator(); cached > CACHE_BYTES && it.hasNext(); ) {
      cached -= it.next().length;
      it.remove();
    }
    return raw;
  }

  synchronized long usedBytes() {
    return used;
  }

  long quota() {
    return quota;
  }

  private void removeEntry(Coll c, Replay.Exchange e) {
    c.obj.deleteString("e." + e.id());
    c.exchanges.remove(e.id());
    release(e.responseHash());
  }

  private void release(String hash) {
    if (refs.merge(hash, -1, Integer::sum) > 0) return;
    refs.remove(hash);
    used -= blobSizes.getOrDefault(hash, 0L);
    dropBlob(hash);
  }

  private void dropBlob(String hash) {
    blobs.deleteByteArray(hash);
    blobSizes.remove(hash);
    byte[] raw = cache.remove(hash);
    if (raw != null) cached -= raw.length;
  }

  private Coll get(String name) {
    Coll c = collections.get(name);
    if (c == null) throw new IllegalArgumentException("No collection named " + name);
    return c;
  }

  private String checkNew(String name) {
    String n = name == null ? "" : name.trim();
    if (!validName(n)) throw new IllegalArgumentException("Collection name must be 1-64 characters");
    if (collections.containsKey(n)) throw new IllegalArgumentException("Collection exists: " + n);
    return n;
  }

  private static boolean validName(String n) {
    return !n.isEmpty() && n.length() <= 64 && n.equals(n.trim());
  }

  private static boolean sameRequest(Replay.Exchange a, Replay.Exchange b) {
    return a.port() == b.port()
        && a.method().equals(b.method())
        && a.scheme().equalsIgnoreCase(b.scheme())
        && a.host().equalsIgnoreCase(b.host())
        && a.path().equals(b.path())
        && a.requestBodyHash().equals(b.requestBodyHash());
  }

  /** Montoya: attach a fresh child, then use the instance Burp hands back. */
  private static PersistedObject child(PersistedObject parent, String key) {
    PersistedObject c = parent.getChildObject(key);
    if (c != null) return c;
    parent.setChildObject(key, PersistedObject.persistedObject());
    return parent.getChildObject(key);
  }

  /** Returns {status line, Content-Type value} from the response head; garbage yields "". */
  private static String[] head(byte[] raw) {
    String text =
        new String(raw, 0, Math.min(raw.length, 65536), StandardCharsets.ISO_8859_1);
    String[] lines = text.split("\r?\n", -1);
    String type = "";
    for (int i = 1; i < lines.length && !lines[i].isEmpty(); i++) {
      int colon = lines[i].indexOf(':');
      if (colon > 0 && lines[i].substring(0, colon).trim().equalsIgnoreCase("content-type")) {
        type = lines[i].substring(colon + 1).trim();
        break;
      }
    }
    return new String[] {lines[0], type};
  }

  private static int status(String statusLine) {
    String[] parts = statusLine.split(" ", 3);
    if (parts.length < 2 || !parts[0].startsWith("HTTP/")) return 0;
    try {
      int s = Integer.parseInt(parts[1].trim());
      return s >= 100 && s <= 999 ? s : 0;
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static String sha256(byte[] b) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static byte[] gzip(byte[] raw) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 4 + 64);
    try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
      gz.write(raw);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }
}
