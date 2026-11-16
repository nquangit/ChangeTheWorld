package changetheworld;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ConfigurationSafetyTest {
  @Test
  void rejectsMalformedDeepAndTrailingJson() {
    for (String value :
        new String[] {
          "{schemaVersion:1,rules:[]}",
          Configuration.empty().toJson() + " {}",
          "{\"schemaVersion\":1,\"rules\":[],\"extra\":"
              + "[".repeat(30)
              + "0"
              + "]".repeat(30)
              + "}"
        }) assertThrows(IllegalArgumentException.class, () -> Configuration.fromJson(value));
  }
}
