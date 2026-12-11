package changetheworld;

import java.util.Objects;

/** Shared data model of the offline (record/replay) module. */
public final class Replay {
  private Replay() {}

  public enum Mode {
    OFF("Off"),
    STRICT("Strict — never reach the network"),
    HYBRID("Hybrid — replay hits, fetch and record misses");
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

  /** Thrown by the store when adding would exceed the project storage quota. */
  public static final class QuotaExceeded extends RuntimeException {
    public QuotaExceeded(String message) {
      super(message);
    }
  }
}
