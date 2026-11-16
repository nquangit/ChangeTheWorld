package changetheworld;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

public final class RuleEngine {
    private record Snapshot(Configuration config, List<Rule.Compiled> rules) {}
    private final AtomicReference<Snapshot> snapshot = new AtomicReference<>(new Snapshot(Configuration.empty(),List.of()));
    public void update(Configuration config) {
        List<Rule.Compiled> compiled = config.rules().stream().map(Rule::compile).toList();
        snapshot.set(new Snapshot(config,compiled));
    }
    public Configuration configuration() { return snapshot.get().config; }
    public Optional<Rule> match(Rule.Request request) {
        Snapshot s = snapshot.get();
        if (!s.config.enabled() || request.path().length() > 16384 || request.host().length() > 1024) return Optional.empty();
        return s.rules.stream().filter(r -> r.matches(request)).map(Rule.Compiled::rule).findFirst();
    }
}
