package changetheworld;

import burp.api.montoya.logging.Logging;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public final class Diagnostics {
  private final Logging logging;
  private final Map<UUID, LongAdder> hits = new ConcurrentHashMap<>();
  private final ArrayDeque<String> events = new ArrayDeque<>();
  private final AtomicLong version = new AtomicLong();

  public Diagnostics(Logging logging) {
    this.logging = logging;
  }

  public void retainRules(List<Rule> rules) {
    Set<UUID> ids = new HashSet<>();
    rules.forEach(r -> ids.add(r.id()));
    hits.keySet().retainAll(ids);
  }

  public long hits(UUID id) {
    var h = hits.get(id);
    return h == null ? 0 : h.sum();
  }

  public long version() {
    return version.get();
  }

  public void record(Rule rule, Rule.Request request, boolean success, String reason) {
    if (success) hits.computeIfAbsent(rule.id(), ignored -> new LongAdder()).increment();
    String message =
        "rule="
            + rule.id()
            + " name="
            + clean(rule.name())
            + " method="
            + clean(request.method())
            + " url="
            + clean(request.safeUrl())
            + " type="
            + rule.type()
            + " execution="
            + rule.executionMode().name()
            + " result="
            + (success ? "success" : "failure")
            + (reason == null ? "" : " reason=" + clean(reason));
    message(message, !success);
  }

  public void message(String value, boolean error) {
    String event = Instant.now() + " " + clean(value);
    synchronized (events) {
      if (events.size() >= 300) events.removeFirst();
      events.addLast(event);
    }
    version.incrementAndGet();
    if (error) logging.logToError(event);
    else logging.logToOutput(event);
  }

  public List<String> events() {
    synchronized (events) {
      return List.copyOf(events);
    }
  }

  private static String clean(String value) {
    String s = value.replaceAll("[\\r\\n\\t\\p{Cntrl}]", " ");
    return s.length() > 2048 ? s.substring(0, 2048) : s;
  }
}
