package changetheworld;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Burp project-options JSON for hostname resolution overrides used by "Go offline". Burp resolves
 * DNS before extension handlers run, so offline hosts need an override. Importing replaces the
 * whole {@code project_options.dns.hostname_resolution} list, so every result carries the full
 * merged list in the shape verified by the P0 spike:
 * {@code {"project_options":{"dns":{"hostname_resolution":[{"enabled":true,"hostname":"h","ip_address":"ip"}]}}}}.
 */
final class OfflineDns {
  private OfflineDns() {}

  /** JSON to import: all existing entries plus one enabled entry per host not yet listed. */
  static String add(String exportedProjectOptionsJson, Collection<String> hosts, String ip) {
    requireIp(ip);
    JsonArray list = entries(exportedProjectOptionsJson);
    Set<String> present = hostnames(list);
    for (String host : hosts) {
      String h = validHost(host);
      if (!present.add(h)) continue;
      JsonObject entry = new JsonObject();
      entry.addProperty("enabled", true);
      entry.addProperty("hostname", h);
      entry.addProperty("ip_address", ip);
      list.add(entry);
    }
    return wrap(list);
  }

  /** Hostnames (lower case) listed in {@code after} but not in {@code before}. */
  static Set<String> added(String before, String after) {
    Set<String> result = hostnames(entries(after));
    result.removeAll(hostnames(entries(before)));
    return result;
  }

  /** JSON to import: existing entries minus those whose host CTW added and whose IP is {@code ip}. */
  static String remove(String exportedProjectOptionsJson, Collection<String> hostsAddedByUs, String ip) {
    requireIp(ip);
    Set<String> ours = new LinkedHashSet<>();
    for (String host : hostsAddedByUs) ours.add(validHost(host));
    JsonArray kept = new JsonArray();
    for (JsonElement e : entries(exportedProjectOptionsJson)) {
      boolean mine = e.isJsonObject()
          && ours.contains(field(e.getAsJsonObject(), "hostname").toLowerCase(Locale.ROOT))
          && ip.equals(field(e.getAsJsonObject(), "ip_address"));
      if (!mine) kept.add(e);
    }
    return wrap(kept);
  }

  static String validHost(String host) {
    if (host == null || host.isBlank() || host.length() > 253
        || host.chars().anyMatch(c -> c <= 0x20 || c == 0x7f || c == '/' || c == '\\' || Character.isWhitespace(c))) {
      throw new IllegalArgumentException("Invalid hostname: " + host);
    }
    return host.toLowerCase(Locale.ROOT);
  }

  private static void requireIp(String ip) {
    if (ip == null || ip.isBlank() || ip.chars().anyMatch(Character::isWhitespace)) {
      throw new IllegalArgumentException("Invalid IP address: " + ip);
    }
  }

  /** Deep copy of the hostname_resolution list, or an empty list when absent. */
  private static JsonArray entries(String json) {
    JsonElement root = JsonParser.parseString(json == null || json.isBlank() ? "{}" : json);
    JsonElement list = path(path(path(root, "project_options"), "dns"), "hostname_resolution");
    return list != null && list.isJsonArray() ? list.getAsJsonArray().deepCopy() : new JsonArray();
  }

  private static Set<String> hostnames(JsonArray list) {
    Set<String> names = new LinkedHashSet<>();
    for (JsonElement e : list) {
      if (e.isJsonObject()) names.add(field(e.getAsJsonObject(), "hostname").toLowerCase(Locale.ROOT));
    }
    return names;
  }

  private static JsonElement path(JsonElement e, String key) {
    return e != null && e.isJsonObject() ? e.getAsJsonObject().get(key) : null;
  }

  private static String field(JsonObject o, String key) {
    JsonElement e = o.get(key);
    return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
  }

  private static String wrap(JsonArray list) {
    JsonObject dns = new JsonObject();
    dns.add("hostname_resolution", list);
    JsonObject options = new JsonObject();
    options.add("dns", dns);
    JsonObject root = new JsonObject();
    root.add("project_options", options);
    return new GsonBuilder().disableHtmlEscaping().create().toJson(root);
  }
}
