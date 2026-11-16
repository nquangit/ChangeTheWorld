package changetheworld;

import burp.api.montoya.persistence.PersistedObject;

/** Called only off the Swing EDT. Never writes global preferences. */
public final class ProjectStore {
  private static final String KEY = "changetheworld.config.v1";
  private final PersistedObject data;

  public ProjectStore(PersistedObject data) {
    this.data = data;
  }

  public Configuration load() {
    String json = data.getString(KEY);
    return json == null ? Configuration.empty() : Configuration.fromJson(json);
  }

  public void save(Configuration configuration) {
    data.setString(KEY, configuration.toJson());
  }
}
