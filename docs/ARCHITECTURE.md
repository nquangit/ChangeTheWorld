# Architecture

## Components

| Component | Responsibility |
|---|---|
| `Extension` | Retained discoverable Montoya entry point; registers Proxy handlers and unload lifecycle |
| `Rule` / `Rule.Compiled` | Immutable validated rule, exact scope, precompiled full-match regex |
| `RuleEngine` | Atomic immutable ordered configuration snapshots, first enabled match |
| `Content` | Swing-independent bounded file provider, raw response validation and response normalization |
| `ProxyHandler` | Proxy-only Montoya adapter; applies once before sending; scoped request cache preparation |
| `Configuration` / `ProjectStore` | Schema 1 JSON, aggregate limits, native project persistence; never preferences |
| `Workspace` | Bounded background I/O queue, load/save coordinator and unload cleanup |
| `MainPanel` | EDT Swing toolbar/table/detail editor, native raw HTTP editor, Save/Discard and diagnostics |
| `TrafficMenu` / `BodyDecoder` | Narrow traffic drafts, bounded decoded body export and file linkage |
| `Diagnostics` | Thread-safe successful hit counts, 300-event ring and sanitized extension logs |

## Response path

1. `handleResponseReceived` returns the same response through `continueWith`.
2. `handleResponseToBeSent` reads the initiating request's destination service/method/path, obtains the first match from one immutable snapshot and acquires one of four processing permits without waiting.
3. `Content` checks the special-status policy, obtains replacement bytes (current file, inline UTF-8 or validated raw response), filters stale/hop-by-hop headers and determines length.
4. The adapter uses native Montoya `withRemovedHeader`, `withStatusCode`, `withReasonPhrase`, `withBody(ByteArray)` and `withAddedHeader`. It preserves the original HTTP version and annotations. It never copies the old response body.
5. The adapter reports the result, releases its permit, and returns the modified response. Unmatched traffic and exceptions return the exact original object. A matching-rule failure does not fall through to later rules.

No HTTP client/server, extra listener, localhost redirect, encapsulation or Burp routing changes exist. Normal upstream network traffic is still necessary. This design avoids depending on the local-server routing used by the referenced [HTTP Mock SOCKS issue](https://github.com/LogicalTrust/BurpHttpMock/issues/8); real SOCKS interoperability is still a pending manual test.

## Threading and lifecycle

Network evaluation uses an `AtomicReference` to an immutable configuration plus compiled rules. Each response has private headers/bytes; shared hit counters are concurrent. Replacements are bounded to four concurrent operations, not queued. Rule table reads and mutations run on the EDT. Context extraction/decompression, export/import and native project storage run on a daemon worker with a 16-item queue. No active file watcher or polling file reader exists. Only the activity/hit UI timer runs periodically.

Queued save tasks are ordered. Unloading disables the engine, stops the Swing timer, cancels queued incidental operations and flushes the latest explicitly saved configuration. The executor shuts down; a non-EDT unload waits at most two seconds before interrupting. An EDT unload leaves the bounded final save to finish on the shutting-down worker. Java filesystem operations can be delayed by the OS; do not use unresponsive network-mounted files. There is no synchronous file I/O on the EDT outside Swing's standard file chooser implementation.

## Storage and limits

One versioned JSON document under `changetheworld.config.v1` stores order, states and rule content/path/configuration. Schema 1 currently rejects future versions; no speculative migrations. Gson invokes record constructors, so persisted/imported rules undergo the same validation as UI saves. Invalid configuration never partially replaces the live snapshot.

The provided Montoya project store isolates projects. Temporary projects use Montoya's memory store. A runtime storage failure keeps live state in memory and reports the need for a JSON backup. No project-specific data is written to preferences, a separate database or the repository. Actual JSON bytes are size checked, with conservative aggregate estimation before activation. File references are portable only when the destination machine has the same absolute paths.

## API verification

Verified against the actual Maven Central `montoya-api-2026.7.jar` using `javap`, and official Javadoc:

- [ProxyResponseHandler](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/proxy/http/ProxyResponseHandler.html): received vs to-be-sent lifecycle.
- [Proxy](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/proxy/Proxy.html): registration of request and response handlers.
- [HttpResponse](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/http/message/responses/HttpResponse.html): immutable native response/message methods.
- [Persistence](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/persistence/Persistence.html): project file or memory semantics for `extensionData()`.
- [UserInterface](https://portswigger.github.io/burp-extensions-montoya-api/javadoc/burp/api/montoya/ui/UserInterface.html): suite tab/context menu/editor creation; no dedicated public select-suite-tab method.
- [Official API source](https://github.com/PortSwigger/burp-extensions-montoya-api), [examples](https://github.com/PortSwigger/burp-extensions-montoya-api-examples), [Maven metadata](https://repo.maven.apache.org/maven2/net/portswigger/burp/extensions/montoya-api/maven-metadata.xml).

The context workflow selects the tab through standard Swing parent tab containers and focuses its draft. Burp layouts that do not expose a parent `JTabbedPane` may require selecting ChangeTheWorld manually. This avoids inventing a Montoya tab-selection method.

Java 21 is inherited from the starter. Maven replaces Gradle because the user explicitly requested it. Montoya is `provided`, never shaded. Gson is the single runtime library and is relocated to avoid dependency collisions with Burp/other extensions. JUnit/Mockito are test-only. Native Montoya concrete message implementations exist only inside Burp, so adapter tests use mocks and cannot certify actual HTTP/2 serialization.

## Deliberate v0.1.0 limitations

No offline mock semantics, interception of other tools, scripting, external process execution, listeners, cloud storage or routing changes. Local File is binary-safe; editable inline/raw content is UTF-8 text. Raw response headers are an intentional full replacement. Unsupported content encodings are rejected during export rather than written as misleading source files. Regex can backtrack: use simple patterns or exact matching. HTTP correctness/cache policy is detailed in README and covered by core tests; browser/proxy integration is tracked separately.
