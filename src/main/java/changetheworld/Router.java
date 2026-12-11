package changetheworld;

import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Traffic router: re-targets requests through Burp's own HTTP stack with {@code withService}.
 * Decisions are taken once at request time from an immutable snapshot of the active profile.
 */
public final class Router {
  public static final int MAX_JSON = 8 * 1024 * 1024;
  private static final Gson JSON =
      new GsonBuilder()
          .setStrictness(Strictness.STRICT)
          .setPrettyPrinting()
          .disableHtmlEscaping()
          .create();
  private static final Pattern COOKIE_DOMAIN = Pattern.compile("(?i);\\s*domain=[^;]*");
  private static final Pattern COOKIE_SECURE = Pattern.compile("(?i);\\s*secure\\s*(?=;|$)");

  /** Persisted router settings: named profiles of ordered routes, one active. */
  public record Config(
      int schemaVersion,
      boolean enabled,
      String active,
      Map<String, List<Route>> profiles,
      List<String> tools) {
    public static final int SCHEMA_VERSION = 1;

    public Config {
      if (schemaVersion != SCHEMA_VERSION)
        throw new IllegalArgumentException("Unsupported router schema");
      Map<String, List<Route>> copy = new LinkedHashMap<>();
      if (profiles != null)
        profiles.forEach(
            (name, routes) -> {
              String key = Objects.requireNonNullElse(name, "").trim();
              if (key.isEmpty() || key.length() > 64)
                throw new IllegalArgumentException("Profile name must be 1..64 characters");
              if (copy.containsKey(key))
                throw new IllegalArgumentException("Duplicate profile " + key);
              List<Route> list = routes == null ? List.of() : List.copyOf(routes);
              if (list.size() > 200)
                throw new IllegalArgumentException("A profile allows at most 200 routes");
              Set<UUID> ids = new HashSet<>();
              for (Route route : list)
                if (!ids.add(Objects.requireNonNull(route, "Route").id()))
                  throw new IllegalArgumentException("Duplicate route ID");
              copy.put(key, list);
            });
      if (copy.isEmpty()) copy.put("Default", List.of());
      if (copy.size() > 32) throw new IllegalArgumentException("At most 32 profiles");
      profiles = Collections.unmodifiableMap(copy);
      active = Objects.requireNonNullElse(active, "").trim();
      if (!copy.containsKey(active)) active = copy.keySet().iterator().next();
      Set<String> scope = new LinkedHashSet<>();
      for (String tool : tools == null ? List.of(ToolType.PROXY.name()) : tools)
        scope.add(ToolType.valueOf(tool).name()); // rejects unknown tool names
      tools = List.copyOf(scope);
    }

    public static Config empty() {
      return new Config(SCHEMA_VERSION, true, "Default", Map.of(), List.of(ToolType.PROXY.name()));
    }

    public List<Route> routes() {
      return profiles.get(active);
    }

    public Config with(boolean enabled, String active, Map<String, List<Route>> profiles,
        List<String> tools) {
      return new Config(SCHEMA_VERSION, enabled, active, profiles, tools);
    }

    /** Copy with the given profile's routes replaced (the profile is created if missing). */
    public Config withRoutes(String profile, List<Route> routes) {
      Map<String, List<Route>> next = new LinkedHashMap<>(profiles);
      next.put(profile, routes);
      return with(enabled, active, next, tools);
    }

    public String toJson() {
      String result = JSON.toJson(this);
      if (result.getBytes(StandardCharsets.UTF_8).length > MAX_JSON)
        throw new IllegalArgumentException("Router configuration exceeds 8 MiB");
      return result;
    }

    public static Config fromJson(String json) {
      if (json == null || json.length() > MAX_JSON)
        throw new IllegalArgumentException("Invalid router configuration size");
      try (var reader = new com.google.gson.stream.JsonReader(new java.io.StringReader(json))) {
        reader.setNestingLimit(16);
        JsonElement tree = JSON.fromJson(reader, JsonElement.class);
        if (reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT)
          throw new IllegalArgumentException("Trailing JSON content");
        if (tree == null || !tree.isJsonObject())
          throw new IllegalArgumentException("Empty router configuration");
        Config result = JSON.fromJson(tree, Config.class);
        if (result == null) throw new IllegalArgumentException("Empty router configuration");
        return result;
      } catch (RuntimeException | java.io.IOException e) {
        throw new IllegalArgumentException("Invalid router configuration JSON", e);
      }
    }
  }

  /** What a route did to one request; kept until its response to undo host-bound headers. */
  public record Applied(
      Route route,
      String fromScheme,
      String fromHost,
      int fromPort,
      String toScheme,
      String toHost,
      int toPort) {
    String note() {
      return "CTW route " + route.name() + " → " + origin(toScheme, toHost, toPort);
    }

    boolean changesOrigin() {
      return !fromScheme.equals(toScheme) || !fromHost.equalsIgnoreCase(toHost) || fromPort != toPort;
    }
  }

  private record Snapshot(Config config, List<Rule.Compiled> routes, Set<ToolType> tools) {}

  private final Predicate<String> inScope;
  private final AtomicReference<Snapshot> snapshot = new AtomicReference<>();

  public Router() {
    this(url -> false);
  }

  public Router(Predicate<String> inScope) {
    this.inScope = Objects.requireNonNull(inScope, "Scope predicate");
    update(Config.empty());
  }

  public void update(Config config) {
    List<Rule.Compiled> compiled =
        config.routes().stream().map(r -> r.matcher().compile(inScope, reason -> {})).toList();
    Set<ToolType> tools = EnumSet.noneOf(ToolType.class);
    config.tools().forEach(t -> tools.add(ToolType.valueOf(t)));
    snapshot.set(new Snapshot(config, compiled, tools));
  }

  public Config config() {
    return snapshot.get().config;
  }

  /** First enabled route of the active profile matching this request, if the tool is in scope. */
  public Applied resolve(MatchInput input, ToolType tool) {
    Snapshot current = snapshot.get();
    if (!current.config.enabled() || tool == null || !current.tools.contains(tool)) return null;
    Rule.Request request = input.request();
    if (request.path().length() > 16384 || request.host().length() > 1024) return null;
    for (int i = 0; i < current.routes.size(); i++)
      if (current.routes.get(i).matches(input))
        return applied(current.config.routes().get(i), request);
    return null;
  }

  /** Router test box: which route wins for a URL and where it goes. Header conditions see none. */
  public String explain(String url) {
    Rule.Request request = parse(url);
    Snapshot current = snapshot.get();
    if (!current.config.enabled()) return "Router is off";
    for (int i = 0; i < current.routes.size(); i++)
      if (current.routes.get(i).matches(new MatchInput(request))) {
        Applied applied = applied(current.config.routes().get(i), request);
        return applied.route().name() + " → "
            + origin(applied.toScheme(), applied.toHost(), applied.toPort())
            + targetPath(applied.route(), request.path());
      }
    return "No route matches; request goes to its original host";
  }

  static Rule.Request parse(String url) {
    java.net.URI uri;
    try {
      uri = new java.net.URI(url.trim());
    } catch (java.net.URISyntaxException e) {
      throw new IllegalArgumentException("Enter an absolute http(s) URL");
    }
    String scheme = Objects.requireNonNullElse(uri.getScheme(), "").toLowerCase(Locale.ROOT);
    if (!Set.of("http", "https").contains(scheme) || uri.getHost() == null)
      throw new IllegalArgumentException("Enter an absolute http(s) URL");
    String path = Objects.requireNonNullElse(uri.getRawPath(), "");
    if (path.isEmpty()) path = "/";
    if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
    int port = uri.getPort() > 0 ? uri.getPort() : defaultPort(scheme);
    return new Rule.Request(scheme, uri.getHost(), port, "GET", path);
  }

  static Applied applied(Route route, Rule.Request request) {
    String scheme = route.targetScheme().isEmpty() ? request.protocol() : route.targetScheme();
    String host = route.targetHost().isEmpty() ? request.host() : route.targetHost();
    int port =
        route.targetPort() > 0
            ? route.targetPort()
            : !scheme.equals(request.protocol()) && request.port() == defaultPort(request.protocol())
                ? defaultPort(scheme)
                : request.port();
    return new Applied(route, request.protocol(), request.host(), request.port(), scheme, host, port);
  }

  static String targetPath(Route route, String path) {
    if (route.pathFrom().isEmpty() || !path.startsWith(route.pathFrom())) return path;
    String result = route.pathTo() + path.substring(route.pathFrom().length());
    return result.startsWith("/") ? result : "/" + result;
  }

  /** Re-targets the request. Burp does not rewrite Host itself (spike P0, A1). */
  public static HttpRequest apply(HttpRequest request, Applied applied) {
    Route route = applied.route();
    HttpRequest result =
        request.withService(
            HttpService.httpService(applied.toHost(), applied.toPort(), applied.toScheme().equals("https")));
    String path = targetPath(route, request.path());
    if (!path.equals(request.path())) result = result.withPath(path);
    if (route.hostHeader() == Route.HostHeader.TARGET && applied.changesOrigin()) {
      String host = authority(applied.toScheme(), applied.toHost(), applied.toPort());
      result = result.hasHeader("Host") ? result.withUpdatedHeader("Host", host) : result.withAddedHeader("Host", host);
    }
    if (route.stripAuth())
      for (var header : request.headers())
        if (header.name().equalsIgnoreCase("Authorization") || header.name().equalsIgnoreCase("Cookie"))
          result = result.withRemovedHeader(header.name());
    return result;
  }

  /** Maps target-bound redirect and cookie headers back to the host the client asked for. */
  public static HttpResponse rewrite(HttpResponse response, Applied applied) {
    if (!applied.route().rewriteResponse()) return response;
    var headers = response.headers();
    List<String[]> next = new ArrayList<>(headers.size());
    boolean changed = false;
    for (var header : headers) {
      String value = rewriteHeader(header.name(), header.value(), applied);
      changed |= !value.equals(header.value());
      next.add(new String[] {header.name(), value});
    }
    if (!changed) return response;
    HttpResponse result = response;
    for (var header : headers) result = result.withRemovedHeader(header.name());
    for (String[] header : next) result = result.withAddedHeader(header[0], header[1]);
    return result;
  }

  static String rewriteHeader(String name, String value, Applied applied) {
    String lower = name.toLowerCase(Locale.ROOT);
    if (lower.equals("location") || lower.equals("content-location"))
      return rewriteUrl(value, applied);
    if (lower.equals("set-cookie") && applied.changesOrigin()) {
      String result = COOKIE_DOMAIN.matcher(value).replaceAll("");
      return applied.fromScheme().equals("http") ? COOKIE_SECURE.matcher(result).replaceAll("") : result;
    }
    return value;
  }

  static String rewriteUrl(String value, Applied applied) {
    String target = origin(applied.toScheme(), applied.toHost(), applied.toPort());
    String rest = value;
    String prefix = "";
    if (value.regionMatches(true, 0, target, 0, target.length())
        && (value.length() == target.length() || "/?#".indexOf(value.charAt(target.length())) >= 0)) {
      prefix = origin(applied.fromScheme(), applied.fromHost(), applied.fromPort());
      rest = value.substring(target.length());
    } else if (!value.startsWith("/") || value.startsWith("//")) return value;
    Route route = applied.route();
    // shortcut: path is mapped back only for a non-empty replacement prefix; add reverse rules if needed.
    if (!route.pathTo().isEmpty() && rest.startsWith(route.pathTo()))
      rest = route.pathFrom() + rest.substring(route.pathTo().length());
    return prefix + rest;
  }

  static int defaultPort(String scheme) {
    return scheme.equals("https") ? 443 : 80;
  }

  static String origin(String scheme, String host, int port) {
    return scheme + "://" + authority(scheme, host, port);
  }

  static String authority(String scheme, String host, int port) {
    String h = host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
    return port == defaultPort(scheme) ? h : h + ":" + port;
  }
}
