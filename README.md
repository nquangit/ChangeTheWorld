# ChangeTheWorld 0.1.2

A Java 21 Burp Suite extension for replacing **Proxy response bodies** with inline UTF-8 text, current local file bytes or a complete raw HTTP response. Built with **Maven** and Montoya **2026.7**.

No local mock server, extra listening port, request tunneling or extra outbound request is used. Burp's SOCKS/upstream configuration is untouched. **The original request still reaches the upstream server**; this is a response override tool, not an offline mock server. Repeater, Intruder, Scanner and extension-generated HTTP traffic are outside the handler's scope.

## Build and install

Requirements: JDK 21+, Maven 3.9+, network access to Maven Central for the first build; Burp with support for the Montoya 2026.7 API and Java 21. Compatibility in a running Burp instance remains to be manually verified.

```sh
mvn clean verify
```

Load **`target/ChangeTheWorld-0.1.2.jar`** through **Extensions → Installed → Add → Java → Select file**. Use the shaded JAR, not `original-ChangeTheWorld-0.1.2.jar`. Montoya is a `provided` dependency and is excluded from the distributable. Gson and RSyntaxTextArea are bundled in private relocated packages; no separate editor installation is needed.

The starter used Gradle. It was deliberately migrated to Maven at the user's request; the original starter is preserved in the first Git commit.

## Rules and matching

Open the **ChangeTheWorld** tab. Add a rule, edit the right-hand form and click **Save**. **Discard** restores the saved rule (or resets a new draft). Changing the selection prompts before discarding edits. Duplicates are new drafts until saved. Use **Actions** above the rule list to duplicate, enable/disable, move or delete a rule. Global enable applies immediately; debug diagnostics and JSON import/export are under **Options**.

The compact multi-line rule list shows enabled state, name, host/port, method, path, override type and successful hit count. The first enabled matching rule wins. If that rule fails, the original response is returned; later rules are not tried.

- Protocol, destination port and HTTP method always match exactly. Method is normalized to uppercase.
- **EXACT**: case-insensitive host, case-sensitive full path. No implicit wildcards.
- **REGEX**: Java regex on **host and path only**, using full `matches()` semantics; host is case-insensitive. Protocol/port/method still match exactly. Patterns compile when configuration is saved/restored, never per response.
- **Match query string** compares the full path and query, including order and encoding. When off, the incoming query is ignored; exact rule paths also drop their query when saved. No URL decoding or query sorting occurs.
- Traffic-created rules default to the original protocol, exact hostname, port, method, complete path/query, and cache disabling. Review before Save; no rule is activated just by opening a draft.
- Regex is trusted user configuration. Java regex has no execution timeout: avoid nested backtracking expressions. Match input is limited to 16 KiB paths and 1 KiB hosts.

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

**Inline Body**: enter UTF-8 text. Original status, applicable headers, cookies and security headers are retained. Existing declared charset parameters are normalized to UTF-8. Blank Content-Type preserves the original media type; a value explicitly overrides it.

**Local File**: choose an absolute file path with Browse. File bytes are read afresh on every hit, including binary content. External editor saves therefore affect subsequent responses without recreating the rule. Content-Type is preserved unless explicitly supplied; choose a charset consistent with your file. Missing, unreadable, non-regular or oversized files fail safely. No file contents are executed, watched or served by a local listener.

**Raw HTTP Response**: use Burp's native HTTP response editor. Enter a status line, headers, blank line and UTF-8 body. Example:

```http
HTTP/1.1 200 OK
Content-Type: application/json; charset=utf-8

{"featureEnabled":true}
```

Malformed headers/status, compressed or chunked raw bodies, raw 1xx/206/304 and raw Content-Range are rejected. Use Local File for binary content. Raw headers intentionally replace the original header set, so include any cookies/security headers you want to retain. Content-Length is normalized. The original transport HTTP version is retained by Montoya; the raw status line does not change the negotiated protocol.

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
- Original **HEAD, 1xx, 204, 205, 206 and 304** responses pass through unchanged and produce an activity entry explaining the skip. This applies to all override types, even a raw 200 override. Raw 204/205 are allowed only with an empty body when the original status is otherwise eligible.
- Optional per-rule **Disable cache** emits `Cache-Control: no-store, no-cache, must-revalidate`, `Pragma: no-cache`, `Expires: 0`. Only requests explicitly matching the first winning rule with this option lose If-None-Match, If-Modified-Since, If-Range and Range, and receive no-cache request headers. HEAD is untouched. Other request headers, including Authorization and Cookie, are preserved.
- Browser memory/disk caches and service workers can avoid network traffic entirely. Disable the browser cache or bypass the service worker while testing. Cache disabling cannot alter requests which never reach Burp.
- Burp handles HTTP/1.1 and HTTP/2 framing. Overrides occur only in `handleResponseToBeSent`; `handleResponseReceived` passes through. This avoids processing the same response at both lifecycle stages.

## Persistence, backup and diagnostics

Rules, order, file paths, content, engine state and debug state are saved through `api.persistence().extensionData()` under a versioned schema. Project rules never use global preferences. Hit counts/activity are session-only.

With a Burp project file, configuration belongs to that project. Without one, Montoya stores it in memory; use **Export JSON** before exiting Burp and **Import JSON** to restore. If native persistence is unavailable or a write fails, the live configuration remains in memory with a diagnostic warning. A malformed/future saved schema disables the engine and retains the stored data until an explicit save. Imports validate all rules before replacing configuration, and require confirmation. Exported content and file paths can be sensitive: choose an appropriate backup location.

The activity panel retains 300 events. Matched events include timestamp, rule ID/name, method, URL with query values redacted, type and success/failure. No bodies, request authorization headers or cookies are logged. Paths and user-entered rule names remain visible. Hits count successful replacements. Debug adds configuration activation information.

Limits: 16 MiB replacement/decoded body, 64 KiB raw header section, 500 rules and approximately 32 MiB serialized configuration (with conservative overhead allowance). Four response replacements can run concurrently; excess matching responses fail open and are logged. A single bounded background queue handles project/file import/export. Disk reads for overrides run in Proxy callback threads; slow disks can delay those matching responses. Application file reads/writes never run on Swing's EDT; standard Swing file choosers handle their own filesystem browsing.

## Validation and development

```sh
mvn test
mvn clean verify
```

Tests run without Burp. They exercise matching, file updates/binary/unreadable cases, response normalization, persistence and concurrency, plus Montoya adapter behavior using test-only mocks and Swing draft/save behavior on the EDT. These do not prove real Burp or browser interoperability.

- [Immediate-response feasibility research — native spoof API, not yet implemented](docs/IMMEDIATE_RESPONSE_RESEARCH.md)
- [Architecture and API verification](docs/ARCHITECTURE.md)
- [Development instructions](docs/DEVELOPMENT.md)
- [Automated test results](docs/TEST_RESULTS.md)
- [Manual integration checklist — pending](docs/MANUAL_TESTS.md)
- [Changelog](CHANGELOG.md)
