package changetheworld;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Immutable persisted rule. Regex is only supported on host and path, using full matches. */
public record Rule(
    UUID id,
    boolean enabled,
    String name,
    String protocol,
    String host,
    int port,
    String method,
    String path,
    boolean matchQuery,
    MatchMode mode,
    OverrideType type,
    String content,
    String file,
    String contentType,
    boolean noCache,
    ExecutionMode executionMode,
    int responseStatus,
    String responseHeaders) {
  public enum ExecutionMode {
    UPSTREAM_RESPONSE("Replace upstream response"),
    IMMEDIATE("Respond immediately");
    private final String label;

    ExecutionMode(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  /** Source compatibility and migration defaults for rules created before schema 2. */
  public Rule(
      UUID id,
      boolean enabled,
      String name,
      String protocol,
      String host,
      int port,
      String method,
      String path,
      boolean matchQuery,
      MatchMode mode,
      OverrideType type,
      String content,
      String file,
      String contentType,
      boolean noCache) {
    this(
        id,
        enabled,
        name,
        protocol,
        host,
        port,
        method,
        path,
        matchQuery,
        mode,
        type,
        content,
        file,
        contentType,
        noCache,
        ExecutionMode.UPSTREAM_RESPONSE,
        200,
        "");
  }

  public enum MatchMode {
    EXACT,
    REGEX
  }

  public enum OverrideType {
    INLINE_BODY,
    LOCAL_FILE,
    RAW_HTTP_RESPONSE
  }

  public Rule {
    executionMode = Objects.requireNonNullElse(executionMode, ExecutionMode.UPSTREAM_RESPONSE);
    if (responseStatus == 0) responseStatus = 200;
    responseHeaders = Objects.requireNonNullElse(responseHeaders, "");
    Content.validateResponseStatus(responseStatus);
    Content.parseHeaders(responseHeaders);
    Objects.requireNonNull(id, "Rule ID");
    Objects.requireNonNull(mode, "Matching mode");
    Objects.requireNonNull(type, "Override type");
    name = required(name, "Name");
    protocol = required(protocol, "Protocol").toLowerCase(Locale.ROOT);
    host = required(host, "Host");
    method = required(method, "Method").toUpperCase(Locale.ROOT);
    path = required(path, "Path");
    if (!matchQuery && mode == MatchMode.EXACT && path.contains("?"))
      path = path.substring(0, path.indexOf('?'));
    content = Objects.requireNonNullElse(content, "");
    file = Objects.requireNonNullElse(file, "");
    contentType = Objects.requireNonNullElse(contentType, "").trim();
    if (!Set.of("http", "https").contains(protocol))
      throw new IllegalArgumentException("Protocol must be http or https");
    if (port < 1 || port > 65535) throw new IllegalArgumentException("Port must be 1..65535");
    if (!method.matches("[!#$%&'*+.^_`|~0-9A-Z-]+"))
      throw new IllegalArgumentException("Invalid HTTP method");
    if (host.length() > 1024 || path.length() > 16384 || name.length() > 256)
      throw new IllegalArgumentException("Rule field too long");
    if (mode == MatchMode.EXACT
        && (!path.startsWith("/")
            || host.chars().anyMatch(c -> Character.isWhitespace(c) || c == '/')))
      throw new IllegalArgumentException("Exact rules need a hostname and a path beginning with /");
    if (contentType.chars().anyMatch(c -> c < 32 || c == 127))
      throw new IllegalArgumentException("Invalid Content-Type");
    if (content.getBytes(StandardCharsets.UTF_8).length > Content.MAX_BODY)
      throw new IllegalArgumentException("Content exceeds 16 MiB");
    if (type == OverrideType.LOCAL_FILE && (file.isBlank() || !Path.of(file).isAbsolute()))
      throw new IllegalArgumentException("Select an absolute file path");
    if (executionMode == ExecutionMode.IMMEDIATE && Set.of("CONNECT", "TRACE").contains(method))
      throw new IllegalArgumentException("Immediate rules do not support CONNECT or TRACE");
    if (type == OverrideType.RAW_HTTP_RESPONSE) Content.parseRaw(content);
  }

  private static String required(String s, String field) {
    if (s == null || s.isBlank()) throw new IllegalArgumentException(field + " is required");
    return s.trim();
  }

  public Compiled compile() {
    return new Compiled(
        this,
        mode == MatchMode.REGEX ? Pattern.compile(host, Pattern.CASE_INSENSITIVE) : null,
        mode == MatchMode.REGEX ? Pattern.compile(path) : null);
  }

  public Rule withId(UUID newId, String newName) {
    return new Rule(
        newId,
        enabled,
        newName,
        protocol,
        host,
        port,
        method,
        path,
        matchQuery,
        mode,
        type,
        content,
        file,
        contentType,
        noCache,
        executionMode,
        responseStatus,
        responseHeaders);
  }

  public Rule withEnabled(boolean value) {
    return new Rule(
        id,
        value,
        name,
        protocol,
        host,
        port,
        method,
        path,
        matchQuery,
        mode,
        type,
        content,
        file,
        contentType,
        noCache,
        executionMode,
        responseStatus,
        responseHeaders);
  }

  public Rule withExecution(ExecutionMode execution, int status, String headers) {
    return new Rule(
        id,
        enabled,
        name,
        protocol,
        host,
        port,
        method,
        path,
        matchQuery,
        mode,
        type,
        content,
        file,
        contentType,
        noCache,
        execution,
        status,
        headers);
  }

  public record Compiled(Rule rule, Pattern hostPattern, Pattern pathPattern) {
    public boolean matches(Request request) {
      if (!rule.enabled
          || !rule.protocol.equals(request.protocol())
          || rule.port != request.port()
          || !rule.method.equals(request.method())) return false;
      String target = request.path();
      if (!rule.matchQuery) {
        int q = target.indexOf('?');
        if (q >= 0) target = target.substring(0, q);
      }
      return rule.mode == MatchMode.EXACT
          ? rule.host.equalsIgnoreCase(request.host()) && rule.path.equals(target)
          : hostPattern.matcher(request.host()).matches() && pathPattern.matcher(target).matches();
    }
  }

  public record Request(String protocol, String host, int port, String method, String path) {
    public String safeUrl() {
      int q = path.indexOf('?');
      return protocol
          + "://"
          + host
          + ":"
          + port
          + (q < 0 ? path : path.substring(0, q) + "?[redacted]");
    }
  }
}
