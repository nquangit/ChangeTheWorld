package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.logging.Logging;
import burp.api.montoya.persistence.PersistedObject;
import burp.api.montoya.proxy.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

class ProxyHandlerTest {
  @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp;
  RuleEngine engine;
  Diagnostics diagnostics;
  ProxyHandler handler;
  InterceptedResponse response;
  HttpRequest request;

  @BeforeEach
  void setup() {
    engine = new RuleEngine();
    diagnostics = new Diagnostics(mock(Logging.class));
    handler = new ProxyHandler(engine, diagnostics);
    request = mock(HttpRequest.class);
    HttpService service = mock(HttpService.class);
    when(service.secure()).thenReturn(true);
    when(service.host()).thenReturn("example.test");
    when(service.port()).thenReturn(443);
    when(request.httpService()).thenReturn(service);
    when(request.method()).thenReturn("GET");
    when(request.path()).thenReturn("/app.js?v=1");
    when(request.headers()).thenReturn(List.of());
    response = mock(InterceptedResponse.class);
    when(response.initiatingRequest()).thenReturn(request);
    when(response.statusCode()).thenReturn((short) 200);
    when(response.reasonPhrase()).thenReturn("OK");
    var headers =
        List.of(
            header("Content-Encoding", "gzip"),
            header("Content-Length", "999"),
            header("Set-Cookie", "session=retained"));
    when(response.headers()).thenReturn(headers);
  }

  static HttpHeader header(String name, String value) {
    HttpHeader h = mock(HttpHeader.class);
    when(h.name()).thenReturn(name);
    when(h.value()).thenReturn(value);
    return h;
  }

  void use(Rule r) {
    engine.update(new Configuration(1, true, false, List.of(r)));
  }

  @Test
  void unmatchedIsSameInstance() {
    assertSame(response, handler.apply(response));
    verify(response, never()).withBody(any(ByteArray.class));
    verify(response, never()).body();
  }

  @Test
  void localFailureIsSameInstance() {
    use(CoreTest.local(temp.resolve("missing-ctw-file")));
    assertSame(response, handler.apply(response));
    assertTrue(diagnostics.events().getFirst().contains("result=failure"));
  }

  @Test
  void nativeReplacementAndSingleLifecycle() {
    Rule rule = CoreTest.rule();
    use(rule);
    HttpResponse modified = mock(HttpResponse.class, RETURNS_SELF);
    when(response.withBody(any(ByteArray.class))).thenReturn(modified);
    ByteArray bytes = mock(ByteArray.class);
    try (var factory = mockStatic(ByteArray.class);
        var received = mockStatic(ProxyResponseReceivedAction.class);
        var sent = mockStatic(ProxyResponseToBeSentAction.class)) {
      factory.when(() -> ByteArray.byteArray(any(byte[].class))).thenReturn(bytes);
      handler.handleResponseReceived(response);
      assertEquals(0, diagnostics.hits(rule.id()));
      received.verify(
          () -> ProxyResponseReceivedAction.continueWith(response, response.annotations()));
      handler.handleResponseToBeSent(response);
      assertEquals(1, diagnostics.hits(rule.id()));
      sent.verify(() -> ProxyResponseToBeSentAction.continueWith(modified, response.annotations()));
      verify(response).withBody(bytes);
      verify(modified).withAddedHeader("Content-Length", "6");
      verify(modified).withAddedHeader("Set-Cookie", "session=retained");
      verify(modified, never()).withAddedHeader(eq("Content-Encoding"), anyString());
      verify(response, never()).body();
    }
  }

  @Test
  void unexpectedApiErrorFailsOpen() {
    use(CoreTest.rule());
    when(response.headers()).thenThrow(new IllegalStateException("API unavailable"));
    assertSame(response, handler.apply(response));
  }

  @Test
  void noCacheRestrictedToExplicitMatch() {
    var headers =
        List.of(
            header("If-None-Match", "old"),
            header("Authorization", "sensitive"),
            header("Range", "bytes=0-10"));
    when(request.headers()).thenReturn(headers);
    use(CoreTest.rule());
    assertSame(request, handler.prepare(request));
    Rule r = CoreTest.rule();
    use(
        new Rule(
            r.id(),
            true,
            r.name(),
            r.protocol(),
            r.host(),
            r.port(),
            r.method(),
            r.path(),
            true,
            r.mode(),
            r.type(),
            r.content(),
            "",
            "",
            true));
    HttpRequest modified = mock(HttpRequest.class, RETURNS_SELF);
    when(request.withRemovedHeader(anyString())).thenReturn(modified);
    assertSame(modified, handler.prepare(request));
    verify(request).withRemovedHeader("If-None-Match");
    verify(modified).withRemovedHeader("Range");
    verify(modified, never()).withRemovedHeader("Authorization");
    verify(modified).withAddedHeader("Cache-Control", "no-cache");
    when(request.path()).thenReturn("/unmatched");
    assertSame(request, handler.prepare(request));
  }

  @Test
  void projectStorageIsolation() {
    PersistedObject first = mock(PersistedObject.class), second = mock(PersistedObject.class);
    var c = new Configuration(1, true, false, List.of(CoreTest.rule()));
    new ProjectStore(first).save(c);
    ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
    verify(first).setString(eq("changetheworld.config.v1"), json.capture());
    when(first.getString(anyString())).thenReturn(json.getValue());
    assertEquals(c, new ProjectStore(first).load());
    assertEquals(Configuration.empty(), new ProjectStore(second).load());
    verify(second).getString("changetheworld.config.v1");
    verifyNoMoreInteractions(second);
  }

  @Test
  void loggingRedactsQueriesAndBoundsEvents() {
    Rule r = CoreTest.rule();
    for (int i = 0; i < 400; i++)
      diagnostics.record(
          r,
          new Rule.Request("https", "example.test", 443, "GET", "/app.js?token=secret"),
          true,
          null);
    assertEquals(300, diagnostics.events().size());
    assertEquals(400, diagnostics.hits(r.id()));
    assertFalse(String.join("\n", diagnostics.events()).contains("token=secret"));
  }
}
