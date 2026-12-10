# ChangeTheWorld 0.2.0

**English** · [Tiếng Việt](README.vi.md)

A Java 21 Burp Suite extension for replacing **Proxy response bodies** with inline UTF-8 text, current local file bytes or a complete raw HTTP response. Built with **Maven** and Montoya **2026.7**.

No local mock server, extra listening port, request tunneling or extra outbound request is used. Burp's SOCKS/upstream configuration is untouched. **Respond immediately suppresses a matching HTTP request and returns configured content using Montoya's native spoof action. Replace upstream response retains the original behavior and waits for upstream.** Repeater, Intruder, Scanner and extension-generated HTTP traffic are outside the handler's scope.

## Build and install

Requirements: JDK 21+, Maven 3.9+, network access to Maven Central for the first build; Burp with support for the Montoya 2026.7 API and Java 21. The extension checks the native spoof factory on load and logs an explicit update-required message if unsupported, without registering handlers. Compatibility in a running Burp instance remains to be manually verified.

```sh
mvn clean verify
```

Load **`target/ChangeTheWorld-0.2.0.jar`** through **Extensions → Installed → Add → Java → Select file**. Use the shaded JAR, not `original-ChangeTheWorld-0.2.0.jar`. Montoya is a `provided` dependency and is excluded from the distributable. Gson and RSyntaxTextArea are bundled in private relocated packages; no separate editor installation is needed.

The starter used Gradle. It was deliberately migrated to Maven at the user's request; the original starter is preserved in the first Git commit.

## Rules and matching

Open the **ChangeTheWorld** tab. Add a rule, edit the right-hand form and click **Save**. **Discard** restores the saved rule (or resets a new draft). Changing the selection prompts before discarding edits. Duplicates are new drafts until saved. Use **Actions** above the rule list to duplicate, enable/disable, move or delete a rule. Global enable applies immediately; debug diagnostics and JSON import/export are under **Options**.

The compact multi-line rule list shows enabled state, name, host/port, method, path, override type and successful hit count. The first enabled matching rule wins. A failing upstream-mode rule returns the original response; a failing immediate rule returns a local error without contacting upstream. Later rules are not tried.

- Protocol, destination port and HTTP method always match exactly. Method is normalized to uppercase.
- **EXACT**: case-insensitive host, case-sensitive full path. No implicit wildcards.
- **REGEX**: Java regex on **host and path only**, using full `matches()` semantics; host is case-insensitive. Protocol/port/method still match exactly. Patterns compile when configuration is saved/restored, never per response.
- **Match query string** compares the full path and query, including order and encoding. When off, the incoming query is ignored; exact rule paths also drop their query when saved. No URL decoding or query sorting occurs.
- Traffic-created rules default to the original protocol, exact hostname, port, method, complete path/query, and cache disabling. Review before Save; no rule is activated just by opening a draft.
- Regex is trusted user configuration. Java regex has no execution timeout: avoid nested backtracking expressions. Match input is limited to 16 KiB paths and 1 KiB hosts.

## Respond immediately — bypass slow application responses

1. Select an existing rule (or create a narrowly scoped one).
2. On **Response**, set **Execution → Respond immediately**.
3. Choose Inline Body, Local File or Raw HTTP Response and configure the replacement content.
4. For Inline/File, set **Content-Type** explicitly for the resource, e.g. `application/javascript`, `text/html; charset=utf-8` or `application/json`. On **Match & options**, set **Response status** (default 200) and optional **Response headers**, one per line. Raw HTTP uses the status/headers in its native editor.
5. **Save**, then reload. The activity entry includes `execution=IMMEDIATE`. The native spoof action supplies the response without waiting for an original HTTP response.

Existing rules, imported schema-1 rules and new drafts default to **Replace upstream response**. You must select Respond immediately to get the new behavior. Changing modes is explicit and only takes effect after Save. Duplicate preserves the selected mode. Status/header configuration applies to immediate Inline/File rules; raw responses use their own full message.

Immediate Inline defaults to `200 OK` and `text/plain; charset=utf-8`; immediate Local File defaults to `200 OK` and `application/octet-stream`. Set the media type appropriate to the browser resource. No original headers are available: configure CORS/CSP or other needed headers explicitly. Captured Content-Type is preserved in traffic drafts; cookies or arbitrary captured response headers are never replayed automatically for Inline/File. Raw response headers remain entirely user-controlled.

If a matching immediate rule cannot read a file, exceeds concurrency capacity or cannot generate its response, it returns a generic local **502** with `Cache-Control: no-store`. It **does not fall back to upstream**, so failures do not reintroduce server timeouts or send an unexpected request. If the native error response itself cannot be constructed, the request is dropped and the failure logged. Detailed file paths/bodies are not returned in the error page. The activity entry reports the failure; successful hit count does not increase.

Immediate HEAD returns representation headers/length with no body. Inline/File status 204/205 requires empty content; 204 omits Content-Length. Full responses are served even when incoming headers contain Range/conditional validators; no partial 206 or conditional 304 is synthesized. CONNECT/TRACE immediate rules are rejected. Other methods use the exact method configured in the rule.

Browser-to-Burp connectivity and HTTPS trust/handshake are still necessary. Montoya documents HTTP request suppression; connection preparation, DNS/TLS behavior, actual HTTP/2 framing and SOCKS/upstream-proxy interaction must still be verified in the installed Burp version. Unmatched resources continue through the network. This extension does not make an entire application work offline unless every required resource is supplied locally.

## Editing workspace

**Response** is the default tab and gives most of the window to the editor. **Match & options** contains host/path/port/method, query and cache settings. Rule name and a scope summary stay visible above the tabs. The rule sidebar can be resized or hidden with **Rules**. Activity is collapsed by default; open it with **Activity**. **Focus editor** hides both side panels and restores your visibility choices when turned off. **Ctrl+S / Cmd+S** saves the rule.

Inline Body uses a native Swing RSyntaxTextArea editor with:

- Line numbers, syntax colors, current-line and matching-bracket highlights, folding, auto-indent and undo/redo.
- Automatic language detection from Content-Type/path (JavaScript, JSON, HTML, CSS, XML), plus a manual language selector.
- Auto/light/dark editor themes, a readable 14-point minimum initial font, font zoom and optional line wrap.
- **Ctrl+F / Cmd+F** opens Find; **Ctrl+H / Cmd+H** opens Replace. Enter/F3 goes forward; Shift+F3 goes backward; Esc closes search.
- Case-sensitive, whole-word and Java-regex matching; Replace and Replace all support capture groups such as `$1` in regex mode. Ctrl+Z undoes replacements. Replace all is size checked before changing the buffer.

Search highlights at most 500 occurrences. For buffers above 2 MiB, only the current search selection is highlighted; caret occurrence highlighting is disabled above 1 MiB. Search executes on demand, avoiding a full scan on every keystroke. Keep regex patterns simple: Java regex has no timeout. These source-editor features apply to **Inline Body**; **Raw HTTP Response** retains Burp's native response editor and its own search controls. Local File rules continue to use your external editor.

## Override types

**Inline Body**: enter UTF-8 text. In Replace upstream response mode, original status, applicable headers, cookies and security headers are retained. In immediate mode the configured status/headers are used. Existing declared charset parameters are normalized to UTF-8. Blank Content-Type preserves the original media type; a value explicitly overrides it.

**Local File**: choose an absolute file path with Browse. File bytes are read afresh on every hit, including binary content. External editor saves therefore affect subsequent responses without recreating the rule. In upstream mode Content-Type is preserved unless explicitly supplied; in immediate mode it comes from configuration or the binary default. Choose a charset consistent with your file. Missing, unreadable, non-regular or oversized files fail safely. No file contents are executed, watched or served by a local listener.

**Raw HTTP Response**: use Burp's native HTTP response editor. Enter a status line, headers, blank line and UTF-8 body. Example:

```http
HTTP/1.1 200 OK
Content-Type: application/json; charset=utf-8

{"featureEnabled":true}
```

Malformed headers/status, compressed or chunked raw bodies, raw 1xx/206/304 and raw Content-Range are rejected. Use Local File for binary content. Raw headers intentionally replace the original header set, so include any cookies/security headers you want to retain. Content-Length is normalized. Upstream mode retains the original HTTP version; immediate mode uses the request's HTTP/1.1 or HTTP/2 message version. Burp controls negotiated wire framing; the raw status line does not change it.

## JavaScript workflow

1. Browse an authorized application through Burp and locate its JavaScript response in **Proxy → HTTP history**.
2. Right-click → **ChangeTheWorld → Export Body and Create Local File Override…**.
3. Select a file such as `/absolute/path/testing/app.js`. Confirm writing the file. The extension opens a narrowly scoped Local File draft in its tab; review and **Save**.
4. Modify that file with your external editor and save it.
5. Reload the page. Check the ChangeTheWorld activity panel and increasing hit count. In browser DevTools → Network, inspect the received JavaScript and verify the edited bytes. Add an innocuous unique comment such as `/* CTW local edit */` to make comparison easy.
6. Edit/save/reload again: the next matching response reads the new file bytes.

The **Create Override** context action instead seeds an Inline Body draft from the response and prepares its raw-response editor with the original status/headers and decoded text. Select another override type before saving. For original special statuses, the raw draft starts as a full 200 response. A selection without a response produces an empty draft. Multiple selections use the first message.

Body export supports identity, gzip and zlib-wrapped deflate, with a decompression size limit. Brotli (`br`), stacked encodings and raw-deflate exports are unsupported: capture an uncompressed response or choose an existing local file. Existing Local File and Inline Body overrides can still replace compressed upstream responses without decompressing them. Inline capture requires valid UTF-8; binary/non-UTF-8 content should use the file workflow. A selected file may be written even if the subsequent draft is discarded.

## HTTP correctness and cache policy

- Every replacement is uncompressed and unchunked. Stale Content-Length, Content-Encoding, Transfer-Encoding, Trailer, range metadata, validators, digests and Age are removed. Hop-by-hop headers, including Connection-nominated fields, are removed. A single Content-Length reflects the replacement byte count (omitted for raw 204).
- Original **HEAD, 1xx, 204, 205, 206 and 304** responses pass through unchanged and produce an activity entry explaining the skip. This applies to all override types in Replace upstream response mode, even a raw 200 override. Immediate mode has its own HEAD/bodyless policy above. Raw 204/205 are allowed only with an empty body when the original status is otherwise eligible.
- Optional per-rule **Disable cache** emits `Cache-Control: no-store, no-cache, must-revalidate`, `Pragma: no-cache`, `Expires: 0`. Only upstream-mode requests explicitly matching the first winning rule with this option lose If-None-Match, If-Modified-Since, If-Range and Range, and receive no-cache request headers. HEAD is untouched. Other request headers, including Authorization and Cookie, are preserved.
- Browser memory/disk caches and service workers can avoid network traffic entirely. Disable the browser cache or bypass the service worker while testing. Cache disabling cannot alter requests which never reach Burp.
- Burp handles HTTP/1.1 and HTTP/2 framing. A single general `HttpHandler` owns request-stage decisions and response-stage replacements, with explicit Proxy tool filtering. Immediate responses are handled at request time; upstream replacements consume a saved decision once. Spoofed/unmatched/duplicate responses have no pending replacement and pass through. This avoids relying on ordering between the Proxy and general HTTP callback families.

## Persistence, backup and diagnostics

Rules, order, file paths, content, engine state and debug state are saved through `api.persistence().extensionData()` under a versioned schema. Schema 2 adds execution mode and immediate response metadata. Schema 1 is migrated in memory with all old rules kept in upstream mode; the existing project storage key is retained. Export schema-1 backups before upgrading if you may downgrade: older extension versions reject schema 2. Project rules never use global preferences. Hit counts/activity are session-only.

With a Burp project file, configuration belongs to that project. Without one, Montoya stores it in memory; use **Export JSON** before exiting Burp and **Import JSON** to restore. If native persistence is unavailable or a write fails, the live configuration remains in memory with a diagnostic warning. A malformed/future saved schema disables the engine and retains the stored data until an explicit save. Imports validate all rules before replacing configuration, and require confirmation. Exported content and file paths can be sensitive: choose an appropriate backup location.

The activity panel retains 300 events. Matched events include timestamp, rule ID/name, method, URL with query values redacted, type and success/failure. No bodies, request authorization headers or cookies are logged. Paths and user-entered rule names remain visible. Hits count successful replacements. Debug adds configuration activation information.

Limits: 16 MiB replacement/decoded body, 64 KiB raw header section, 500 rules and approximately 32 MiB serialized configuration (with conservative overhead allowance). Four content-generation/replacement operations can run concurrently; excess immediate requests receive a local 502, while excess upstream replacements retain the real response and are logged. Pending upstream decisions are limited to 512 entries, an estimated 64 MiB retained payload budget and a 10-minute TTL. When that capacity is exhausted, the upstream request proceeds without an override; expired responses pass through. Rule edits/global enable changes apply to new requests; in-flight upstream requests use their saved rule until completion/expiry. Unload clears pending decisions. A single bounded background queue handles project/file import/export. Disk reads for overrides run in HTTP callback threads; slow disks can delay those matching responses. Application file reads/writes never run on Swing's EDT; standard Swing file choosers handle their own filesystem browsing.

## Validation and development

```sh
mvn test
mvn clean verify
```

Tests run without Burp. They exercise matching, file updates/binary/unreadable cases, response normalization, persistence and concurrency, plus Montoya adapter behavior using test-only mocks and Swing draft/save behavior on the EDT. These do not prove real Burp or browser interoperability.

- [Immediate-response API research and implementation rationale](docs/IMMEDIATE_RESPONSE_RESEARCH.md)
- [Architecture and API verification](docs/ARCHITECTURE.md)
- [Development instructions](docs/DEVELOPMENT.md)
- [Automated test results](docs/TEST_RESULTS.md)
- [Manual integration checklist — pending](docs/MANUAL_TESTS.md)
- [Changelog](CHANGELOG.md)
