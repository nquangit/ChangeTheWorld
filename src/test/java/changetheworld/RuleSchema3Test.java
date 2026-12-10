package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.params.HttpParameterType;
import burp.api.montoya.http.message.params.ParsedHttpParameter;
import burp.api.montoya.http.message.requests.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RuleSchema3Test {
  private Rule rule(
      String protocol,
      String host,
      Rule.HostMode hostMode,
      String ports,
      String methods,
      String path,
      Rule.PathMode pathMode,
      List<MatchCondition> conditions,
      boolean inScopeOnly) {
    return new Rule(
        UUID.randomUUID(),
        true,
        "rule",
        protocol,
        host,
        hostMode,
        ports,
        methods,
        path,
        pathMode,
        false,
        conditions,
        inScopeOnly,
        Rule.OverrideType.INLINE_BODY,
        "body",
        "",
        "",
        false,
        Rule.ExecutionMode.UPSTREAM_RESPONSE,
        200,
        "");
  }

  private Rule rule(List<MatchCondition> conditions) {
    return rule(
        "https",
        "example.test",
        Rule.HostMode.EXACT,
        "443",
        "GET",
        "/x",
        Rule.PathMode.EXACT,
        conditions,
        false);
  }

  private MatchInput input(String protocol, String host, int port, String method, String path) {
    return new MatchInput(new Rule.Request(protocol, host, port, method, path));
  }

  @Test
  void matchesProtocolHostPortMethodAndPathModes() {
    assertTrue(
        rule("any", "*", Rule.HostMode.WILDCARD, "*", "*", "/", Rule.PathMode.PREFIX, List.of(), false)
            .compile()
            .matches(input("http", "anything.test", 8123, "PATCH", "/nested")));

    Rule wildcard =
        rule(
            "https",
            "*.example.com",
            Rule.HostMode.WILDCARD,
            "80,443,8000-8100",
            "get, post",
            "/assets/*/main?.js",
            Rule.PathMode.GLOB,
            List.of(),
            false);
    assertTrue(wildcard.compile().matches(input("https", "a.b.example.com", 8080, "POST", "/assets/x/main1.js")));
    assertFalse(wildcard.compile().matches(input("https", "example.com", 8080, "POST", "/assets/x/main1.js")));
    assertFalse(wildcard.compile().matches(input("https", "a.example.com", 8080, "POST", "/assets/x/y/main1.js")));

    Rule globStar =
        rule("https", "example.test", Rule.HostMode.EXACT, "443", "GET", "/a/*/z", Rule.PathMode.GLOB, List.of(), false);
    Rule globDoubleStar =
        rule("https", "example.test", Rule.HostMode.EXACT, "443", "GET", "/a/**/z", Rule.PathMode.GLOB, List.of(), false);
    assertFalse(globStar.compile().matches(input("https", "example.test", 443, "GET", "/a/b/c/z")));
    assertTrue(globDoubleStar.compile().matches(input("https", "example.test", 443, "GET", "/a/b/c/z")));

    Rule regex =
        rule("https", ".*\\.TEST", Rule.HostMode.REGEX, "443", "GET", "/x/[0-9]+", Rule.PathMode.REGEX, List.of(), false);
    assertTrue(regex.compile().matches(input("https", "api.test", 443, "GET", "/x/12")));
    assertFalse(regex.compile().matches(input("https", "api.test", 443, "GET", "/x/ab")));
  }

  @Test
  void exactPrefixAndQueryBehaviorStayDistinct() {
    Rule exact = rule(List.of());
    Rule prefix =
        rule("https", "example.test", Rule.HostMode.EXACT, "443", "GET", "/x", Rule.PathMode.PREFIX, List.of(), false);
    assertTrue(exact.compile().matches(input("https", "EXAMPLE.TEST", 443, "GET", "/x?q=1")));
    assertTrue(prefix.compile().matches(input("https", "example.test", 443, "GET", "/xyz?q=1")));

    Rule withQuery =
        new Rule(
            exact.id(), exact.enabled(), exact.name(), exact.protocol(), exact.host(), exact.hostMode(),
            exact.ports(), exact.methods(), "/x?q=1", exact.pathMode(), true, exact.conditions(),
            exact.inScopeOnly(), exact.type(), exact.content(), exact.file(), exact.contentType(),
            exact.noCache(), exact.executionMode(), exact.responseStatus(), exact.responseHeaders());
    assertTrue(withQuery.compile().matches(input("https", "example.test", 443, "GET", "/x?q=1")));
    assertFalse(withQuery.compile().matches(input("https", "example.test", 443, "GET", "/x?q=2")));
  }

  @Test
  void validatesListsWildcardsAndImmediateTunnelMethods() {
    assertThrows(IllegalArgumentException.class, () -> rule("https", "a*b.test", Rule.HostMode.WILDCARD, "443", "GET", "/", Rule.PathMode.EXACT, List.of(), false));
    assertThrows(IllegalArgumentException.class, () -> rule("https", "x", Rule.HostMode.EXACT, "0", "GET", "/", Rule.PathMode.EXACT, List.of(), false));
    assertThrows(IllegalArgumentException.class, () -> rule("https", "x", Rule.HostMode.EXACT, "1-70000", "GET", "/", Rule.PathMode.EXACT, List.of(), false));
    assertThrows(IllegalArgumentException.class, () -> rule("https", "x", Rule.HostMode.EXACT, "443", "GET, BAD METHOD", "/", Rule.PathMode.EXACT, List.of(), false));

    Rule base = rule("https", "x", Rule.HostMode.EXACT, "443", "GET,CONNECT", "/", Rule.PathMode.EXACT, List.of(), false);
    assertThrows(
        IllegalArgumentException.class,
        () -> base.withExecution(Rule.ExecutionMode.IMMEDIATE, 200, ""));
    Rule anyImmediate =
        rule("https", "x", Rule.HostMode.EXACT, "443", "*", "/", Rule.PathMode.EXACT, List.of(), false)
            .withExecution(Rule.ExecutionMode.IMMEDIATE, 200, "");
    assertFalse(anyImmediate.compile().matches(input("https", "x", 443, "CONNECT", "/")));
  }

  @Test
  void everyConditionFieldSupportsEveryOperatorAndNegation() {
    for (MatchCondition.Field field : MatchCondition.Field.values()) {
      MatchInput input = requestData(field);
      String name = field == MatchCondition.Field.BODY ? "ignored" : key(field);
      for (MatchCondition.Operator operator : MatchCondition.Operator.values()) {
        String value =
            switch (operator) {
              case EXISTS -> "";
              case EQUALS -> "a b";
              case CONTAINS -> " b";
              case REGEX -> "a\\sb";
            };
        MatchCondition condition = new MatchCondition(field, name, operator, value, false);
        assertTrue(rule(List.of(condition)).compile().matches(input), field + " " + operator);
        assertFalse(
            rule(List.of(new MatchCondition(field, name, operator, value, true))).compile().matches(input),
            field + " negated " + operator);
      }
    }
  }

  @Test
  void repeatedHeadersAndEncodedQueryValuesUseAnyMatchingValue() {
    var query = List.of(parameter("q", "wrong"), parameter("q", "a%20b"));
    var headers = List.of(header("X-Api", "wrong"), header("x-api", "a b"));
    HttpRequest request = mock(HttpRequest.class);
    when(request.parameters(HttpParameterType.URL)).thenReturn(query);
    when(request.headers()).thenReturn(headers);
    MatchInput input = new MatchInput(new Rule.Request("https", "example.test", 443, "GET", "/x?q=a%20b"), request);
    assertTrue(rule(List.of(new MatchCondition(MatchCondition.Field.QUERY_PARAM, "q", MatchCondition.Operator.EQUALS, "a b", false))).compile().matches(input));
    assertTrue(rule(List.of(new MatchCondition(MatchCondition.Field.HEADER, "X-API", MatchCondition.Operator.EQUALS, "a b", false))).compile().matches(input));
  }

  @Test
  void bodyMatchingReadsAtMostFirst64KiBWithUtf8Replacement() {
    byte[] prefix = "start-✓".getBytes(StandardCharsets.UTF_8);
    byte[] body = new byte[MatchInput.MAX_BODY_BYTES + 20];
    Arrays.fill(body, (byte) 'a');
    System.arraycopy(prefix, 0, body, 0, prefix.length);
    byte[] afterLimit = "hidden-marker".getBytes(StandardCharsets.UTF_8);
    System.arraycopy(afterLimit, 0, body, MatchInput.MAX_BODY_BYTES, afterLimit.length);
    HttpRequest request = mock(HttpRequest.class);
    ByteArray bytes = mock(ByteArray.class);
    ByteArray prefixBytes = mock(ByteArray.class);
    when(bytes.length()).thenReturn(body.length);
    when(bytes.subArray(0, MatchInput.MAX_BODY_BYTES)).thenReturn(prefixBytes);
    when(prefixBytes.getBytes())
        .thenReturn(Arrays.copyOf(body, MatchInput.MAX_BODY_BYTES));
    when(request.body()).thenReturn(bytes);
    MatchInput input = new MatchInput(new Rule.Request("https", "example.test", 443, "GET", "/x"), request);
    assertTrue(rule(List.of(new MatchCondition(MatchCondition.Field.BODY, "", MatchCondition.Operator.CONTAINS, "start-✓", false))).compile().matches(input));
    assertFalse(rule(List.of(new MatchCondition(MatchCondition.Field.BODY, "", MatchCondition.Operator.CONTAINS, "hidden-marker", false))).compile().matches(input));
  }

  @Test
  void requestReadFailuresDoNotEscapeMatcher() {
    HttpRequest request = mock(HttpRequest.class);
    when(request.headers()).thenThrow(new IllegalStateException("unavailable"));
    MatchInput input = new MatchInput(new Rule.Request("https", "example.test", 443, "GET", "/x"), request);
    assertDoesNotThrow(
        () ->
            assertFalse(
                rule(List.of(new MatchCondition(MatchCondition.Field.HEADER, "X", MatchCondition.Operator.EXISTS, "", false)))
                    .compile()
                    .matches(input)));
  }

  @Test
  void catastrophicConditionRegexTimesOutAndCallbackIsRateLimited() {
    byte[] body = ("a".repeat(MatchInput.MAX_BODY_BYTES - 1) + "!").getBytes(StandardCharsets.UTF_8);
    HttpRequest request = mock(HttpRequest.class);
    ByteArray bytes = mock(ByteArray.class);
    when(bytes.length()).thenReturn(body.length);
    when(bytes.getBytes()).thenReturn(body);
    when(request.body()).thenReturn(bytes);
    MatchInput input = new MatchInput(new Rule.Request("https", "example.test", 443, "GET", "/x"), request);
    Rule slow = rule(List.of(new MatchCondition(MatchCondition.Field.BODY, "", MatchCondition.Operator.REGEX, "^(a+)+$", false)));
    AtomicInteger diagnostics = new AtomicInteger();
    RuleEngine engine = new RuleEngine(url -> true, (ignored, reason) -> diagnostics.incrementAndGet());
    engine.update(new Configuration(3, true, false, List.of(slow)));
    assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertTrue(engine.match(input).isEmpty()));
    assertTrue(engine.match(input).isEmpty());
    assertEquals(1, diagnostics.get());
  }

  @Test
  void conditionRegexSearchesWhileHostAndPathRegexMatchWholeValue() {
    byte[] body = "{\"op\":\"token\"}".getBytes(StandardCharsets.UTF_8);
    HttpRequest request = mock(HttpRequest.class);
    ByteArray bytes = mock(ByteArray.class);
    when(bytes.length()).thenReturn(body.length);
    when(bytes.getBytes()).thenReturn(body);
    when(request.body()).thenReturn(bytes);
    MatchInput input = new MatchInput(new Rule.Request("https", "example.test", 443, "GET", "/x"), request);
    assertTrue(rule(List.of(new MatchCondition(MatchCondition.Field.BODY, "", MatchCondition.Operator.REGEX, "tok.n", false))).compile().matches(input));
    assertFalse(rule(List.of(new MatchCondition(MatchCondition.Field.BODY, "", MatchCondition.Operator.REGEX, "^tok.n$", false))).compile().matches(input));
  }

  @Test
  void scopeRunsLastAndExplainReportsFirstFailureAndWinner() {
    List<String> checked = new ArrayList<>();
    Rule first = rule(List.of());
    first = new Rule(
        first.id(), true, "first", first.protocol(), first.host(), first.hostMode(), first.ports(),
        "GET", first.path(), first.pathMode(), first.matchQuery(), first.conditions(), false,
        first.type(), first.content(), first.file(), first.contentType(), first.noCache(),
        first.executionMode(), first.responseStatus(), first.responseHeaders());
    Rule winner = first.withId(UUID.randomUUID(), "winner").withMethods("POST").withInScopeOnly(true);
    Rule later = winner.withId(UUID.randomUUID(), "later").withInScopeOnly(false);
    RuleEngine engine = new RuleEngine(url -> { checked.add(url); return true; }, (r, reason) -> {});
    engine.update(new Configuration(3, true, false, List.of(first, winner, later)));
    MatchInput input = input("https", "example.test", 443, "POST", "/x?secret=1");

    assertEquals(winner, engine.match(input).orElseThrow());
    assertEquals(List.of("https://example.test:443/x?secret=1"), checked);
    List<RuleEngine.Explanation> explanations = engine.explain(input);
    assertEquals("method POST not in GET", explanations.get(0).reason());
    assertTrue(explanations.get(1).matched());
    assertTrue(explanations.get(1).winner());
    assertTrue(explanations.get(2).matched());
    assertFalse(explanations.get(2).winner());

    RuleEngine outside = new RuleEngine(url -> false, (r, reason) -> {});
    outside.update(new Configuration(3, true, false, List.of(winner)));
    assertTrue(outside.match(input).isEmpty());
  }

  @Test
  void explainMarksRequestOnlyConditionsAsNotEvaluatedWithoutRequestData() {
    for (MatchCondition.Field field :
        List.of(MatchCondition.Field.HEADER, MatchCondition.Field.COOKIE, MatchCondition.Field.BODY)) {
      String name = field == MatchCondition.Field.BODY ? "" : "X-Api";
      Rule rule =
          rule(List.of(new MatchCondition(field, name, MatchCondition.Operator.EXISTS, "", false)));
      RuleEngine engine = new RuleEngine(url -> true, (r, reason) -> {});
      engine.update(new Configuration(3, true, false, List.of(rule)));
      RuleEngine.Explanation explanation =
          engine.explain(input("https", "example.test", 443, "GET", "/x")).getFirst();
      assertFalse(explanation.matched());
      String subject = field.name().toLowerCase(Locale.ROOT);
      assertEquals(
          (field == MatchCondition.Field.BODY ? subject : subject + " X-Api")
              + " not evaluated: no request data",
          explanation.reason());
    }
  }

  private MatchInput requestData(MatchCondition.Field field) {
    // Build nested mocks before stubbing: Mockito rejects stubbing inside thenReturn(...).
    var query = List.of(parameter("q", "a%20b"));
    var cookies = List.of(parameter("cookie", "a b"));
    var headers = List.of(header("X-Test", "wrong"), header("x-test", "a b"));
    HttpRequest request = mock(HttpRequest.class);
    when(request.parameters(HttpParameterType.URL)).thenReturn(query);
    when(request.parameters(HttpParameterType.COOKIE)).thenReturn(cookies);
    when(request.headers()).thenReturn(headers);
    ByteArray bytes = mock(ByteArray.class);
    when(bytes.length()).thenReturn(3);
    when(bytes.getBytes()).thenReturn("a b".getBytes(StandardCharsets.UTF_8));
    when(request.body()).thenReturn(bytes);
    return new MatchInput(new Rule.Request("https", "example.test", 443, "GET", "/x?q=a%20b"), request);
  }

  private String key(MatchCondition.Field field) {
    return switch (field) {
      case QUERY_PARAM -> "q";
      case HEADER -> "X-Test";
      case COOKIE -> "cookie";
      case BODY -> "";
    };
  }

  private ParsedHttpParameter parameter(String name, String value) {
    ParsedHttpParameter parameter = mock(ParsedHttpParameter.class);
    when(parameter.name()).thenReturn(name);
    when(parameter.value()).thenReturn(value);
    return parameter;
  }

  private HttpHeader header(String name, String value) {
    HttpHeader header = mock(HttpHeader.class);
    when(header.name()).thenReturn(name);
    when(header.value()).thenReturn(value);
    return header;
  }
}
