# Immediate responses without upstream — feasibility research

Date: 2026-11-17 (UTC+07:00). Historical research status: API verified and compile-only probe passed. **Implemented in v0.2.0** using a single general HttpHandler for both execution modes to avoid cross-family callback ordering. Existing v0.1.2 behavior described below is historical; live Burp integration tests remain pending. See README and ARCHITECTURE.md for the delivered behavior.

## Finding and correction

Montoya **2026.7 already provides** `RequestToBeSentAction.spoof(HttpResponse[, Annotations])` on the general `HttpHandler` API. Official documentation states that it suppresses the HTTP request and returns the supplied response. This is a supported native API, not a localhost redirect, extra outbound request or internal/private Burp method.

The earlier conclusion that a native extension cannot respond before forwarding was incomplete: it examined `ProxyRequestReceivedAction` and `ProxyRequestToBeSentAction`, which do not offer spoofing, but overlooked **`burp.api.montoya.http.handler.RequestToBeSentAction`**. These similarly named interfaces have different capabilities. The original request-stage limitation therefore does not apply to this other API.

Sources:

- [RequestToBeSentAction Javadoc](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/http/handler/RequestToBeSentAction.html): the two `spoof` overloads and their suppression semantics.
- [Official source](https://github.com/PortSwigger/burp-extensions-montoya-api/blob/main/src/main/java/burp/api/montoya/http/handler/RequestToBeSentAction.java): delegates to `requestResult(SPOOF_RESPONSE, null, httpResponse, annotations)`.
- [HttpHandler](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/http/handler/HttpHandler.html): registration via `api.http().registerHttpHandler(handler)`, invoked before sending requests across Burp tools.
- [HttpRequestToBeSent](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/http/handler/HttpRequestToBeSent.html): `toolSource()`, `messageId()`, service, method, path and annotations.
- [ToolSource](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/core/ToolSource.html): restrict execution to `ToolType.PROXY` using `isFromTool`.
- [PortSwigger contributor confirmation, September 24, 2026](https://github.com/PortSwigger/extension-portal/issues/236): recommends HttpHandler response spoofing to prevent duplicate traffic. See the September 24 comment.

The actual locally resolved `montoya-api-2026.7.jar` was inspected using `javap` and `javap -c`; it contains both overloads, `RequestAction.SPOOF_RESPONSE` and the factory delegation above. A small Java 21 handler was compiled against that artifact, using Proxy-only filtering, a narrowly scoped example rule and `spoof(response, request.annotations())`. Compilation succeeded. This probe was created under `/tmp`, not registered in Burp, bundled in the release or used to send traffic.

## Applicable design

```text
Browser → existing Burp Proxy → request-stage rule matching
                                  ├─ immediate matching rule → generated response → Browser
                                  └─ no match / response-mode rule → normal upstream path
```

Use `api.http().registerHttpHandler(...)`. The first action in `handleHttpRequestToBeSent` must check `request.toolSource().isFromTool(ToolType.PROXY)`. All other tools return the original request with `continueWith`. Next evaluate the same immutable ordered snapshot, global switch and first-enabled-match policy as the existing engine.

For a winning immediate rule, build a complete native `HttpResponse` from validated configuration and current local bytes, then return `RequestToBeSentAction.spoof(response, request.annotations())`. Do not call `api.http().sendRequest`, forward to another server or issue a background duplicate request. Do not implement this through the Proxy request action interface: it lacks this method.

The API contract eliminates dependency on an original **HTTP response** for matched immediate requests. However, it does not specify every detail of connection setup, HTTPS CONNECT/TLS, DNS pre-resolution or handler order relative to other extensions. Do not promise zero connection attempts or universal offline HTTPS behavior until verified in the user's actual Burp version. An HTTPS client still needs a working connection/TLS session with Burp itself. Unmatched page resources still use upstream as usual.

The installed Burp runtime must implement the spoof factory functionality; compiling with a new API JAR alone cannot add it to an old Burp version. This research verified the API artifact, not the user's Burp build or the earliest compatible Burp release.

## Recommended product behavior

Add an explicit per-rule execution mode, rather than silently changing saved rules:

| Mode | Upstream request | Response metadata | Intended use |
|---|---|---|---|
| Replace upstream response (current) | Sent; response required | Preserve applicable original status/headers | Modify real responses while observing server behavior |
| Respond immediately | Suppressed by native spoof action | Configured status/headers or a saved template | Serve local JS/HTML/CSS/JSON/binary content despite slow/unavailable application responses |

Preserve existing imported/project rules as response mode during schema migration. For the user's desired workflow, make the new mode visible alongside the response type. The execution-mode decision must respect the first winning rule; do not skip an earlier response-mode rule to find a later immediate one.

### Metadata and correctness

Immediate responses have no original status/headers to preserve. Inline/File should start with an explicit `200 OK` and an editable Content-Type; optionally let the user capture a safe response template from traffic. Raw HTTP uses its configured status and header block. Do not replay captured Set-Cookie or dynamic authorization-related response data implicitly. Users who need CORS/CSP/other response headers must be able to configure them. Existing response-mode header preservation remains unchanged.

Reuse bounded providers and normalization, but separate generation from the current `Content.replace` policy, which requires an upstream status and skips special statuses. For immediate HEAD requests return metadata with no message body; define length semantics deliberately. Immediate responses must not accidentally emit stale Content-Encoding, Transfer-Encoding, validators or partial-content fields. Conditional/range requests can receive a full non-partial response according to a documented policy; unsupported methods such as CONNECT must stay outside immediate rules. Keep the existing raw status validation unless deliberately extending it.

### Failure behavior

For an immediate rule, a missing/unreadable/oversized file should **default to a local error response**, e.g. `502 Bad Gateway`, with no-store headers and a generic message. Record the detailed rule-level diagnostic without exposing filesystem paths/body contents to the website. This keeps the request from unexpectedly reaching upstream and avoids reintroducing the timeout. A deliberate per-rule fallback to upstream could be offered, clearly labeled as potentially slow. The same choice must cover concurrency limits and internal generation errors. Existing response-mode fail-open semantics can remain intact.

### Avoiding duplicate work

Do not assume spoofed responses bypass ProxyResponseHandler; the documentation does not guarantee callback ordering. Define one owner per execution mode. Prefer making the response-stage handler ignore immediate-mode rules based on request correlation, with bounded and expiring state when correlation is necessary. Verify message IDs across native callbacks before relying on them. Count and log one successful override per request. Exercise rule edits/global-toggle changes while requests are in flight; mode ownership must not depend solely on a different later configuration snapshot.

## Verification required before shipping

1. API/runtime compatibility check in the actual installed Burp version, with an explicit unsupported-version message.
2. Upstream test endpoint delayed longer than the normal timeout: matched immediate response returns promptly and the endpoint records **zero HTTP requests** from that test. No matching traffic must leak through a duplicate callback.
3. Repeat with the authorized upstream stopped, a destination without a usable route and a DNS/TLS failure scenario; record whether Burp performs any connection preparation before invoking this handler.
4. HTTP and HTTPS, HTTP/1.1 and HTTP/2, embedded browser and external Chromium.
5. SOCKS and upstream HTTP proxy on/off: matched HTTP requests remain suppressed; unmatched requests retain normal routing. Inspect any connection-setup behavior separately.
6. Exact/query/regex scope, priority, global/disabled states, Repeater/Intruder/Scanner/extension traffic unaffected.
7. Inline, raw, live-file edits and binary byte-for-byte handling; file failure and capacity failure return the chosen local error without waiting for upstream.
8. HEAD/conditional/range handling, configured Content-Type/CORS/security headers, cache normalization, no cookie replay and no duplicate hits.
9. Concurrent requests, rules edited during callbacks, bounded correlation cleanup and extension unload/reload.

Unit tests and the compile probe establish API/type-level feasibility. They do not establish real networking, event ordering or runtime compatibility. No live integration result is claimed here.

## Other approaches considered

| Approach | Assessment for this project |
|---|---|
| Native `HttpHandler` spoof | Preferred: documented native suppression, existing Burp listener, no routing changes or helper server |
| Browser-level interception | Possible alternative outside this extension's current architecture; browser-specific and needs its own integration |
| Local mock server / proxy redirect | Conflicts with the original constraints and introduces the routing/SOCKS concerns the design was avoiding |
| Changing path/method or shortening timeouts | Still depends on upstream and cannot guarantee the desired behavior |
| `drop()` alone | Drops the request; does not deliver the desired HTTP response |
| Replacing an eventual Burp error page | Still waits for failure and may not enter the needed callback; does not solve the problem |
| Private reflection/internal Burp API | Unnecessary with supported spoof functionality available |

**Conclusion:** a supported native implementation path exists within Montoya 2026.7. It preserves the no-extra-server/no-extra-port/no-extra-request constraints while requiring a new general HttpHandler registration with strict Proxy filtering, explicit immediate response metadata and deliberate failure/duplicate-processing policies. This research preceded the v0.2.0 implementation; v0.1.2 itself remains unchanged.
