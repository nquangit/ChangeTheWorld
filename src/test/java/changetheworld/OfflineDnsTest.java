package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OfflineDnsTest {
  private static final String EXPORTED = """
      {"project_options":{"dns":{"hostname_resolution":[
        {"enabled":false,"hostname":"user.test","ip_address":"10.0.0.5"},
        {"enabled":true,"hostname":"Shared.test","ip_address":"192.168.1.1"}],
        "lookup_policy":"use_system_default"},"connections":{"timeouts":{}}},"proxy":{}}""";

  private static JsonArray list(String json) {
    return JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("project_options")
        .getAsJsonObject("dns").getAsJsonArray("hostname_resolution");
  }

  @Test
  void addKeepsUserEntriesAndSkipsDuplicates() {
    String json = OfflineDns.add(EXPORTED, List.of("shared.test", "api.test", "API.test"), "127.0.0.1");
    JsonArray l = list(json);
    assertEquals(3, l.size());
    assertEquals(list(EXPORTED).get(0), l.get(0));
    assertEquals(list(EXPORTED).get(1), l.get(1));
    assertEquals(JsonParser.parseString("{\"enabled\":true,\"hostname\":\"api.test\",\"ip_address\":\"127.0.0.1\"}"), l.get(2));
    assertEquals(Set.of("project_options"), JsonParser.parseString(json).getAsJsonObject().keySet());
    assertEquals(Set.of("api.test"), OfflineDns.added(EXPORTED, json));
  }

  @Test
  void removeDeletesOnlyOurEntries() {
    String withOurs = OfflineDns.add(EXPORTED, List.of("api.test", "cdn.test"), "127.0.0.1");
    // user later points cdn.test elsewhere: not ours any more
    String edited = withOurs.replace("\"hostname\":\"cdn.test\",\"ip_address\":\"127.0.0.1\"",
        "\"hostname\":\"cdn.test\",\"ip_address\":\"10.9.9.9\"");
    JsonArray l = list(OfflineDns.remove(edited, List.of("api.test", "cdn.test", "user.test"), "127.0.0.1"));
    assertEquals(3, l.size());
    assertEquals("user.test", l.get(0).getAsJsonObject().get("hostname").getAsString());
    assertEquals("10.9.9.9", l.get(2).getAsJsonObject().get("ip_address").getAsString());
  }

  @Test
  void roundTripRestoresOriginalList() {
    String added = OfflineDns.add(EXPORTED, List.of("a.test", "b.test"), "127.0.0.1");
    Set<String> ours = OfflineDns.added(EXPORTED, added);
    assertEquals(Set.of("a.test", "b.test"), ours);
    assertEquals(list(EXPORTED), list(OfflineDns.remove(added, ours, "127.0.0.1")));
    assertEquals(0, list(OfflineDns.add("{}", List.of(), "127.0.0.1")).size());
  }

  @Test
  void rejectsInvalidHosts() {
    for (String bad : new String[] {"", " ", "a b", "a/b", "x".repeat(254)}) {
      assertThrows(IllegalArgumentException.class, () -> OfflineDns.add(EXPORTED, List.of(bad), "127.0.0.1"), bad);
    }
    assertThrows(IllegalArgumentException.class, () -> OfflineDns.add(EXPORTED, List.of("a.test"), " "));
  }
}
