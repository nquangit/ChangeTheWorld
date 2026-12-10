package changetheworld;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

public final class RuleEngine {
  private static final long DIAGNOSTIC_INTERVAL_NANOS = 60_000_000_000L;

  public record Explanation(String ruleName, boolean matched, String reason, boolean winner) {}

  private record Snapshot(Configuration config, List<Rule.Compiled> rules) {}

  private final Predicate<String> inScope;
  private final BiConsumer<Rule, String> diagnostics;
  private final Map<UUID, Long> lastDiagnostic = new ConcurrentHashMap<>();
  private final AtomicReference<Snapshot> snapshot =
      new AtomicReference<>(new Snapshot(Configuration.empty(), List.of()));

  public RuleEngine() {
    this(url -> false, (rule, reason) -> {});
  }

  public RuleEngine(Predicate<String> inScope) {
    this(inScope, (rule, reason) -> {});
  }

  public RuleEngine(Predicate<String> inScope, BiConsumer<Rule, String> diagnostics) {
    this.inScope = Objects.requireNonNull(inScope, "Scope predicate");
    this.diagnostics = Objects.requireNonNull(diagnostics, "Diagnostics callback");
  }

  public void update(Configuration config) {
    List<Rule.Compiled> compiled =
        config.rules().stream()
            .map(rule -> rule.compile(inScope, reason -> report(rule, reason)))
            .toList();
    lastDiagnostic.keySet().retainAll(config.rules().stream().map(Rule::id).toList());
    snapshot.set(new Snapshot(config, compiled));
  }

  public Configuration configuration() {
    return snapshot.get().config;
  }

  public Optional<Rule> match(MatchInput input) {
    Snapshot current = snapshot.get();
    Rule.Request request = input.request();
    if (!current.config.enabled()
        || request.path().length() > 16384
        || request.host().length() > 1024) return Optional.empty();
    return current.rules.stream()
        .filter(rule -> rule.matches(input))
        .map(Rule.Compiled::rule)
        .findFirst();
  }

  public List<Explanation> explain(MatchInput input) {
    Snapshot current = snapshot.get();
    Rule.Request request = input.request();
    if (request.path().length() > 16384 || request.host().length() > 1024)
      return current.rules.stream()
          .map(r -> new Explanation(r.rule().name(), false, "request too long to match", false))
          .toList();
    List<Explanation> result = new ArrayList<>(current.rules.size());
    boolean won = false;
    for (Rule.Compiled compiled : current.rules) {
      Rule.MatchResult match =
          current.config.enabled()
              ? compiled.evaluate(input)
              : new Rule.MatchResult(false, "engine disabled");
      boolean winner = match.matched() && !won;
      if (winner) won = true;
      result.add(
          new Explanation(
              compiled.rule().name(), match.matched(), match.reason(), winner));
    }
    return List.copyOf(result);
  }

  private void report(Rule rule, String reason) {
    long now = System.nanoTime();
    lastDiagnostic.compute(
        rule.id(),
        (id, last) -> {
          if (last == null || now - last >= DIAGNOSTIC_INTERVAL_NANOS) {
            try {
              diagnostics.accept(rule, reason);
            } catch (RuntimeException ignored) {
              // Diagnostics must never affect request matching.
            }
            return now;
          }
          return last;
        });
  }
}
