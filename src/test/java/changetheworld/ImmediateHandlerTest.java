package changetheworld;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import burp.api.montoya.core.*;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.handler.*;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.logging.Logging;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

class ImmediateHandlerTest {
  @TempDir Path temp;
  RuleEngine engine;
  Diagnostics diagnostics;
  OverrideHttpHandler handler;
  HttpRequestToBeSent request;
  HttpResponseReceived response;
  ToolSource source;
  HttpResponse local;
  RequestToBeSentAction spoof, pass, drop;
  ResponseReceivedAction returned;
  MockedStatic<RequestToBeSentAction> actions;
  MockedStatic<ResponseReceivedAction> responses;
  MockedStatic<ByteArray> bytes;
  MockedStatic<HttpResponse> factory;
  byte[] message;

  @BeforeEach
  void setup() {
    engine = new RuleEngine();
    diagnostics = new Diagnostics(mock(Logging.class));
    handler = new OverrideHttpHandler(engine, diagnostics);
    request = mock(HttpRequestToBeSent.class);
    source = mock(ToolSource.class);
    when(source.isFromTool(ToolType.PROXY)).thenReturn(true);
    when(request.toolSource()).thenReturn(source);
    when(request.method()).thenReturn("GET");
    when(request.path()).thenReturn("/app.js?v=1");
    when(request.httpVersion()).thenReturn("HTTP/2");
    when(request.messageId()).thenReturn(123);
    when(request.headers()).thenReturn(List.of());
    var service = mock(HttpService.class);
    when(service.secure()).thenReturn(true);
    when(service.host()).thenReturn("example.test");
    when(service.port()).thenReturn(443);
    when(request.httpService()).thenReturn(service);
    response = mock(HttpResponseReceived.class);
    when(response.toolSource()).thenReturn(source);
    when(response.messageId()).thenReturn(123);
    when(response.statusCode()).thenReturn((short) 200);
    when(response.reasonPhrase()).thenReturn("OK");
    when(response.headers()).thenReturn(List.of());
    local = mock(HttpResponse.class, RETURNS_SELF);
    spoof = mock(RequestToBeSentAction.class);
    pass = mock(RequestToBeSentAction.class);
    drop = mock(RequestToBeSentAction.class);
    returned = mock(ResponseReceivedAction.class);
    actions = mockStatic(RequestToBeSentAction.class);
    responses = mockStatic(ResponseReceivedAction.class);
    bytes = mockStatic(ByteArray.class);
    factory = mockStatic(HttpResponse.class);
    ByteArray data = mock(ByteArray.class);
    bytes
        .when(() -> ByteArray.byteArray(any(byte[].class)))
        .thenAnswer(
            call -> {
              message = (byte[]) call.getRawArguments()[0];
              return data;
            });
    factory.when(() -> HttpResponse.httpResponse(any(ByteArray.class))).thenReturn(local);
    actions
        .when(() -> RequestToBeSentAction.spoof(any(HttpResponse.class), any()))
        .thenReturn(spoof);
    actions
        .when(() -> RequestToBeSentAction.continueWith(any(HttpRequest.class), any()))
        .thenReturn(pass);
    actions.when(() -> RequestToBeSentAction.drop(any())).thenReturn(drop);
    responses
        .when(() -> ResponseReceivedAction.continueWith(any(HttpResponse.class), any()))
        .thenReturn(returned);
  }

  @AfterEach
  void cleanup() {
    handler.close();
    factory.close();
    bytes.close();
    responses.close();
    actions.close();
  }

  Rule immediate() {
    return CoreTest.rule().withExecution(Rule.ExecutionMode.IMMEDIATE, 200, "");
  }

  void use(Rule... rules) {
    engine.update(new Configuration(2, true, false, List.of(rules)));
  }

  String wire() {
    return new String(message, StandardCharsets.UTF_8);
  }

  @Test
  void startupCheckRejectsUnsupportedNativeFactory() {
    factory.when(() -> HttpResponse.httpResponse(anyString())).thenReturn(local);
    actions.when(() -> RequestToBeSentAction.spoof(local)).thenReturn(spoof);
    when(spoof.action()).thenReturn(RequestAction.SPOOF_RESPONSE);
    assertDoesNotThrow(OverrideHttpHandler::verifySpoofSupport);
    when(spoof.action()).thenReturn(RequestAction.CONTINUE);
    assertThrows(UnsupportedOperationException.class, OverrideHttpHandler::verifySpoofSupport);
  }

  @Test
  void headLocalErrorAndSuccessHaveNoWireBody() {
    Rule r = CoreTest.rule();
    Rule head =
        new Rule(
                r.id(),
                true,
                r.name(),
                r.protocol(),
                r.host(),
                r.port(),
                "HEAD",
                r.path(),
                true,
                r.mode(),
                r.type(),
                r.content(),
                "",
                "",
                false)
            .withExecution(Rule.ExecutionMode.IMMEDIATE, 200, "");
    when(request.method()).thenReturn("HEAD");
    use(head);
    assertSame(spoof, handler.handleHttpRequestToBeSent(request));
    assertTrue(wire().endsWith("\r\n\r\n"));
    assertTrue(wire().contains("Content-Length: 6\r\n"));
    handler = new OverrideHttpHandler(engine, diagnostics, new Semaphore(0));
    assertSame(spoof, handler.handleHttpRequestToBeSent(request));
    assertTrue(wire().startsWith("HTTP/1.1 502"));
    assertTrue(wire().endsWith("\r\n\r\n"));
  }

  @Test
  void matchedRequestSpoofsBeforeAnyResponseExists() {
    Rule rule = immediate();
    use(rule);
    assertSame(
        spoof, handler.handleHttpRequestToBeSent(request), () -> diagnostics.events().toString());
    assertTrue(wire().endsWith("héllo"));
    assertTrue(wire().contains("Content-Length: 6\r\n"));
    verify(local).withHttpVersion("HTTP/2");
    assertEquals(1, diagnostics.hits(rule.id()));
    actions.verify(
        () -> RequestToBeSentAction.continueWith(any(HttpRequest.class), any()), never());
    verifyNoInteractions(response);
  }

  @Test
  void unmatchedDisabledAndOtherToolsStayUntouched() {
    use(immediate());
    when(request.path()).thenReturn("/other");
    assertSame(pass, handler.handleHttpRequestToBeSent(request));
    when(request.path()).thenReturn("/app.js?v=1");
    use(immediate().withEnabled(false));
    assertSame(pass, handler.handleHttpRequestToBeSent(request));
    use(immediate());
    engine.update(new Configuration(2, false, false, List.of(immediate())));
    assertSame(pass, handler.handleHttpRequestToBeSent(request));
    use(immediate());
    when(source.isFromTool(ToolType.PROXY)).thenReturn(false);
    assertSame(pass, handler.handleHttpRequestToBeSent(request));
    actions.verify(() -> RequestToBeSentAction.spoof(any(HttpResponse.class), any()), never());
    assertNull(message);
  }

  @Test
  void firstUpstreamRuleWinsOverLaterImmediateRule() {
    use(CoreTest.rule(), immediate().withId(UUID.randomUUID(), "later"));
    assertSame(pass, handler.handleHttpRequestToBeSent(request));
    assertNull(message);
  }

  @Test
  void missingFileReturnsLocal502WithNoUpstreamFallback() {
    Rule rule =
        CoreTest.local(temp.resolve("private-missing-file"))
            .withExecution(Rule.ExecutionMode.IMMEDIATE, 200, "");
    use(rule);
    assertSame(
        spoof, handler.handleHttpRequestToBeSent(request), () -> diagnostics.events().toString());
    assertTrue(wire().startsWith("HTTP/1.1 502 Bad Gateway\r\n"));
    assertTrue(wire().contains("Cache-Control: no-store"));
    assertFalse(wire().contains(temp.toString()));
    assertEquals(0, diagnostics.hits(rule.id()));
    actions.verify(
        () -> RequestToBeSentAction.continueWith(any(HttpRequest.class), any()), never());
  }

  @Test
  void exhaustedCapacityStillReturnsLocalError() {
    handler = new OverrideHttpHandler(engine, diagnostics, new Semaphore(0));
    use(immediate());
    assertSame(
        spoof, handler.handleHttpRequestToBeSent(request), () -> diagnostics.events().toString());
    assertTrue(wire().startsWith("HTTP/1.1 502"));
    actions.verify(
        () -> RequestToBeSentAction.continueWith(any(HttpRequest.class), any()), never());
  }

  @Test
  void nativeSpoofFailureDropsInsteadOfContactingServer() {
    use(immediate());
    actions
        .when(() -> RequestToBeSentAction.spoof(any(HttpResponse.class), any()))
        .thenThrow(new UnsupportedOperationException());
    assertSame(drop, handler.handleHttpRequestToBeSent(request));
    actions.verify(
        () -> RequestToBeSentAction.continueWith(any(HttpRequest.class), any()), never());
  }

  @Test
  void syntheticResponseIsNotModifiedAfterRuleChanges() {
    Rule r = immediate();
    use(r);
    handler.handleHttpRequestToBeSent(request);
    use(CoreTest.rule());
    assertSame(returned, handler.handleHttpResponseReceived(response));
    verify(response, never()).withBody(any(ByteArray.class));
    assertEquals(1, diagnostics.hits(r.id()));
  }

  @Test
  void upstreamDecisionSurvivesRuleEditsAndDuplicateCallbackIsIgnored() {
    Rule r = CoreTest.rule();
    use(r);
    handler.handleHttpRequestToBeSent(request);
    use(immediate());
    HttpResponse modified = mock(HttpResponse.class, RETURNS_SELF);
    when(response.withBody(any(ByteArray.class))).thenReturn(modified);
    handler.handleHttpResponseReceived(response);
    assertEquals(1, diagnostics.hits(r.id()));
    handler.handleHttpResponseReceived(response);
    verify(response, times(1)).withBody(any(ByteArray.class));
  }

  @Test
  void unmatchedRequestCannotGainRuleWhileInFlight() {
    handler.handleHttpRequestToBeSent(request);
    use(CoreTest.rule());
    handler.handleHttpResponseReceived(response);
    verify(response, never()).withBody(any(ByteArray.class));
  }

  @Test
  void closedHandlerClearsPendingDecisionsAndForwardsNewTraffic() {
    use(CoreTest.rule());
    handler.handleHttpRequestToBeSent(request);
    handler.close();
    handler.handleHttpResponseReceived(response);
    verify(response, never()).withBody(any(ByteArray.class));
    use(immediate());
    assertSame(pass, handler.handleHttpRequestToBeSent(request));
  }
}
