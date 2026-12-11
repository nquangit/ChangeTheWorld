package changetheworld;

import java.util.*;

/** Shared data model of the offline (record/replay) module. */
public final class Replay {
  private Replay() {}

  public enum Mode {
    OFF("Off"),
    STRICT("Strict — never reach the network"),
    HYBRID("Hybrid — replay hits, fetch and record misses"),
    RECORD("Record — always fetch, update recordings");
    private final String label;

    Mode(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  /**
   * One recorded exchange (metadata only). The raw upstream response bytes (status line, headers
   * and body exactly as received, including Content-Encoding) are stored once per SHA-256 in the
   * blob store and referenced by {@code responseHash}.
   *
   * @param path path including the raw query string, as sent by the client
   * @param requestBodyHash lowercase hex SHA-256 of the request body, or "" when empty
   * @param size length of the raw response in bytes (uncompressed)
   * @param source "history", "har", "menu" or "record"
   */
  public record Exchange(
      String id,
      String method,
      String scheme,
      String host,
      int port,
      String path,
      String requestBodyHash,
      int status,
      String contentType,
      long size,
      String responseHash,
      long recordedAt,
      String source) {
    public Exchange {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(method, "method");
      Objects.requireNonNull(scheme, "scheme");
      Objects.requireNonNull(host, "host");
      Objects.requireNonNull(path, "path");
      requestBodyHash = Objects.requireNonNullElse(requestBodyHash, "");
      contentType = Objects.requireNonNullElse(contentType, "");
      Objects.requireNonNull(responseHash, "responseHash");
      source = Objects.requireNonNullElse(source, "");
    }

    public String url() {
      return scheme + "://" + Router.authority(scheme, host, port) + path;
    }
  }

  /**
   * Input for adding an exchange: produced by imports and by live recording.
   *
   * @param rawResponse full raw HTTP/1.x response bytes (head + body) as received upstream
   */
  public record Draft(
      String method,
      String scheme,
      String host,
      int port,
      String path,
      byte[] requestBody,
      byte[] rawResponse,
      String source) {
    public Draft {
      Objects.requireNonNull(method, "method");
      Objects.requireNonNull(scheme, "scheme");
      Objects.requireNonNull(host, "host");
      Objects.requireNonNull(path, "path");
      requestBody = requestBody == null ? new byte[0] : requestBody;
      Objects.requireNonNull(rawResponse, "rawResponse");
    }
  }

  /**
   * A frozen copy of a collection's exchanges (blobs are shared, not copied).
   *
   * @param auto true for snapshots CTW takes before destructive operations (newest 10 are kept)
   */
  public record Snapshot(
      String id, String collection, String name, long createdAt, boolean auto, int count) {}

  /** One difference between two exchange sets; {@code left} null = added, {@code right} null = removed. */
  public record Change(String key, Exchange left, Exchange right) {
    public String kind() {
      return left == null ? "added" : right == null ? "removed" : "changed";
    }
  }

  /** Identity of a recording: method, URL and request body. */
  public static String key(Exchange e) {
    return e.method().toUpperCase(Locale.ROOT) + " " + e.url() + " " + e.requestBodyHash();
  }

  /** Recordings that were added, removed or whose response bytes differ, ordered by key. */
  public static List<Change> diff(List<Exchange> left, List<Exchange> right) {
    Map<String, Exchange> a = new TreeMap<>(), b = new TreeMap<>();
    left.forEach(e -> a.put(key(e), e));
    right.forEach(e -> b.put(key(e), e));
    Set<String> keys = new TreeSet<>(a.keySet());
    keys.addAll(b.keySet());
    List<Change> result = new ArrayList<>();
    for (String k : keys) {
      Exchange l = a.get(k), r = b.get(k);
      if (l == null || r == null || !l.responseHash().equals(r.responseHash()))
        result.add(new Change(k, l, r));
    }
    return result;
  }

  /** Thrown by the store when adding would exceed the project storage quota. */
  public static final class QuotaExceeded extends RuntimeException {
    public QuotaExceeded(String message) {
      super(message);
    }
  }
}
