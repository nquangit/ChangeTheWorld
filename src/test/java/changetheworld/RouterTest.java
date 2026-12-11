package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.core.Annotations;
import burp.api.montoya.core.ToolSource;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.*;
import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.logging.Logging;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;

class RouterTest {
  static Route route(String host, String scheme, String target, int port) {
    return Route.of("to " + target, host, scheme, target, port);
  }

  static Router.Config config(List<String> tools, Route... routes) {
    return new Router.Config(1, true, "uat", Map.of("uat", List.of(routes)), tools);
  }

  static MatchInput input(String url) {
    return new MatchInput(Router.parse(url));
  }

  @Test
  void configRoundTripDefaultsAndValidation() {
    Router.Config c = config(null, route("prod.test", "https", "uat.test", 0));
    assertEquals(List.of("PROXY"), c.tools());
    assertEquals(c, Router.Config.fromJson(c.toJson()));
    assertEquals("uat", new Router.Config(1, true, "gone", c.profiles(), null).active());
    assertEquals("Default", Router.Config.empty().active());
    assertThrows(IllegalArgumentException.class,
        () -> new Router.Config(1, true, "", Map.of(), List.of("NOPE")));
    assertThrows(IllegalArgumentException.class,
        () -> Router.Config.fromJson("{\"schemaVersion\":1} trailing"));
    assertThrows(IllegalArgumentException.class, () -> Route.of("x", "prod.test", "", "", 0));
    assertThrows(IllegalArgumentException.class,
        () -> Route.of("x", "prod.test", "", "uat.test:8443", 0));
  }

  @Test
  void toolScopeEnableAndFirstMatchWins() {
    Router router = new Router();
    Route first = route("prod.test", "https", "uat.test", 0);
    Route second = route("prod.test", "https", "dev.test", 0);
    router.update(config(null, first, second));
    assertEquals(first, router.resolve(input("https://prod.test/a"), ToolType.PROXY).route());
    assertNull(router.resolve(input("https://prod.test/a"), ToolType.REPEATER));
    assertNull(router.resolve(input("https://other.test/a"), ToolType.PROXY));
    assertNull(router.resolve(input("https://prod.test/a"), null));
    router.update(config(List.of("PROXY", "REPEATER"), first.withEnabled(false), second));
    assertEquals(second, router.resolve(input("https://prod.test/a"), ToolType.REPEATER).route());
    router.update(config(null, first).with(false, "uat", config(null, first).profiles(), null));
    assertNull(router.resolve(input("https://prod.test/a"), ToolType.PROXY));
  }

  @Test
  void portsPathsAndExplain() {
    var toHttps = Router.applied(route("prod.test", "https", "", 0), Router.parse("http://prod.test/"));
    assertEquals(443, toHttps.toPort());
    var custom = Router.applied(route("prod.test", "", "uat.test", 0), Router.parse("http://prod.test:8080/"));
    assertEquals(8080, custom.toPort());
    assertEquals("http", custom.toScheme());
    Route api = new Route(UUID.randomUUID(), true, "api", "any", "prod.test", Rule.HostMode.EXACT,
        "*", "*", "/", Rule.PathMode.PREFIX, List.of(), false, "", "", 0, "/api/v1/", "/v2/",
        Route.HostHeader.TARGET, false, true);
    assertEquals("/v2/users?id=1", Router.targetPath(api, "/api/v1/users?id=1"));
    assertEquals("/other", Router.targetPath(api, "/other"));
    Router router = new Router();
    router.update(config(null, api));
    assertEquals("api → https://prod.test/v2/x", router.explain("https://prod.test/api/v1/x"));
    assertTrue(router.explain("https://nope.test/").startsWith("No route"));
    assertThrows(IllegalArgumentException.class, () -> router.explain("prod.test/x"));
  }

  @Test
  void responseHeadersMapBackToTheClientOrigin() {
    Route api = new Route(UUID.randomUUID(), true, "api", "any", "prod.test", Rule.HostMode.EXACT,
        "*", "*", "/", Rule.PathMode.PREFIX, List.of(), false, "https", "uat.test", 8443,
        "/api/", "/v2/", Route.HostHeader.TARGET, false, true);
    var a = Router.applied(api, Router.parse("http://prod.test/api/x"));
    assertEquals("http://prod.test/api/login?a=1",
        Router.rewriteHeader("Location", "https://UAT.test:8443/v2/login?a=1", a));
    assertEquals("/api/home", Router.rewriteHeader("Location", "/v2/home", a));
    assertEquals("https://uat.test:84430/x",
        Router.rewriteHeader("Location", "https://uat.test:84430/x", a));
    assertEquals("https://elsewhere.test/v2/x",
        Router.rewriteHeader("Location", "https://elsewhere.test/v2/x", a));
    assertEquals("sid=1; Path=/; HttpOnly",
        Router.rewriteHeader("Set-Cookie", "sid=1; Domain=.uat.test; Path=/; Secure; HttpOnly", a));
    assertEquals("x", Router.rewriteHeader("X-Other", "x", a));
  }

  @Nested
  class Handler {
    MockedStatic<RequestToBeSentAction> actions;
    MockedStatic<ResponseReceivedAction> responses;
    MockedStatic<HttpService> services;
    Router router = new Router();
    RuleEngine engine = new RuleEngine();
    OverrideHttpHandler handler;
    HttpRequestToBeSent request = mock(HttpRequestToBeSent.class);
    HttpRequest routed = mock(HttpRequest.class, RETURNS_SELF);
    Annotations notes = mock(Annotations.class);
    ToolSource source = mock(ToolSource.class);
    HttpService target = mock(HttpService.class);
    List<Object[]> continued = new ArrayList<>();

    @BeforeEach
    void setup() {
      handler = new OverrideHttpHandler(engine, router, new Diagnostics(mock(Logging.class)));
      actions = mockStatic(RequestToBeSentAction.class);
      responses = mockStatic(ResponseReceivedAction.class);
      services = mockStatic(HttpService.class);
      actions
          .when(() -> RequestToBeSentAction.continueWith(any(HttpRequest.class), any()))
          .thenAnswer(call -> {
            continued.add(call.getArguments());
            return mock(RequestToBeSentAction.class);
          });
      responses
          .when(() -> ResponseReceivedAction.continueWith(any(HttpResponse.class), any()))
          .thenAnswer(call -> {
            continued.add(call.getArguments());
            return mock(ResponseReceivedAction.class);
          });
      services.when(() -> HttpService.httpService("uat.test", 8443, true)).thenReturn(target);
      HttpService service = mock(HttpService.class);
      when(service.secure()).thenReturn(true);
      when(service.host()).thenReturn("prod.test");
      when(service.port()).thenReturn(443);
      when(request.httpService()).thenReturn(service);
      when(request.method()).thenReturn("GET");
      when(request.path()).thenReturn("/login");
      when(request.messageId()).thenReturn(7);
      when(request.toolSource()).thenReturn(source);
      when(request.annotations()).thenReturn(notes);
      when(notes.withNotes(anyString())).thenReturn(notes);
      HttpHeader cookie = RouterTestHeaders.header("Cookie", "prod=secret");
      when(request.headers()).thenReturn(List.of(cookie));
      when(request.withService(target)).thenReturn(routed);
      when(source.toolType()).thenReturn(ToolType.REPEATER);
    }

    @AfterEach
    void cleanup() {
      handler.close();
      services.close();
      responses.close();
      actions.close();
    }

    Route uat(boolean strip) {
      return new Route(UUID.randomUUID(), true, "uat", "any", "prod.test", Rule.HostMode.EXACT,
          "*", "*", "/", Rule.PathMode.PREFIX, List.of(), false, "https", "uat.test", 8443, "",
          "", Route.HostHeader.TARGET, strip, true);
    }

    @Test
    void repeaterIsUntouchedUntilItsToolIsEnabled() {
      router.update(config(null, uat(false)));
      handler.handleHttpRequestToBeSent(request);
      assertSame(request, continued.getFirst()[0]);
      verify(request, never()).withService(any());
    }

    @Test
    void routesRewritesHostStripsAuthNotesAndMapsTheResponseBack() {
      router.update(config(List.of("REPEATER"), uat(true)));
      handler.handleHttpRequestToBeSent(request);
      assertSame(routed, continued.getFirst()[0]);
      verify(routed).withAddedHeader("Host", "uat.test:8443");
      verify(routed).withRemovedHeader("Cookie");
      verify(notes).withNotes("CTW route uat → https://uat.test:8443");

      HttpResponseReceived response = mock(HttpResponseReceived.class, RETURNS_SELF);
      when(response.messageId()).thenReturn(7);
      when(response.toolSource()).thenReturn(source);
      HttpHeader location = RouterTestHeaders.header("Location", "https://uat.test:8443/home");
      when(response.headers()).thenReturn(List.of(location));
      handler.handleHttpResponseReceived(response);
      verify(response).withAddedHeader("Location", "https://prod.test/home");
      // The decision is consumed once.
      clearInvocations(response);
      handler.handleHttpResponseReceived(response);
      verify(response, never()).withAddedHeader(anyString(), anyString());
    }

    @Test
    void routeFailureSendsTheOriginalRequest() {
      router.update(config(List.of("REPEATER"), uat(false)));
      when(request.withService(target)).thenThrow(new IllegalStateException("boom"));
      handler.handleHttpRequestToBeSent(request);
      assertSame(request, continued.getFirst()[0]);
    }
  }
}

final class RouterTestHeaders {
  static HttpHeader header(String name, String value) {
    HttpHeader h = mock(HttpHeader.class);
    when(h.name()).thenReturn(name);
    when(h.value()).thenReturn(value);
    return h;
  }
}
