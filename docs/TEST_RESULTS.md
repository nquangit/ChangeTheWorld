# Automated verification — v0.3.0

- `mvn -o -B clean verify` (WSL, JDK 21.0.7, Maven 3.9.12): **97 tests, 0 failures, 0 errors, 0 skipped**, BUILD SUCCESS.
- New coverage: schema-3 host/path modes, port and method lists, every condition field × operator with NOT, repeated headers, URL-decoded parameters, 64 KiB body prefix, 50 ms regex deadline with rate-limited diagnostics, Target-scope gate, `explain`, schema 1/2 → 3 migration and schema 4 rejection; large-content mode, background document loading with stale-load cancellation, Save refused while loading, undo after load, Format JSON, background Replace all; background rule activation with locking, inline validation errors, filter/selection, On-column toggle, diagnostics-version timer, Ctrl+D not taken from the editor; condition table, normalized form after Save, traffic drafts, rule tester on the worker and HTML-disabled results.
- Installable JAR: `target/ChangeTheWorld-0.3.0.jar` (1,824,966 bytes), SHA-256 `b567f18e4c6cc8f9fd8e97bbcccf9658d6a924cb14c09add79cc2be6093ba5ca`. Contains `Extension.class`, no `burp/api/montoya/`.
- `xvfb-run -a mvn -Dtest=UiTest -Dctw.uiPreview=true test` rendered `target/ui-preview.png` (Burp editors mocked).
- Not covered: a live Burp/browser session. [MANUAL_TESTS.md](MANUAL_TESTS.md) remains pending.

## Previous: v0.2.0

Date: 2026-11-17 (UTC+07:00).

Environment: Linux WSL2, OpenJDK 21.0.7, Apache Maven 3.9.12. Montoya 2026.7. Runtime libraries: relocated Gson 2.13.2 and RSyntaxTextArea 4.0.1. Tests: JUnit 5.13.4 / Mockito 5.20.0.

## Build

```sh
xvfb-run -a mvn -o -B -Dmaven.repo.local=/tmp/changetheworld-m2 -Dctw.uiPreview=true clean verify
```

**BUILD SUCCESS.** 15 production and 10 test source files compiled for Java 21. Full local build log: `target/build-verification.log`; XML/text reports: `target/surefire-reports/`. A headless Maven test run also passed all 57 tests. Xvfb is only needed for optional visual preview rendering.

| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| CodeEditorTest | 5 | 0 | 0 | 0 |
| ConfigurationSafetyTest | 1 | 0 | 0 | 0 |
| ContentTest | 7 | 0 | 0 | 0 |
| CoreTest | 13 | 0 | 0 | 0 |
| ImmediateContentTest | 7 | 0 | 0 | 0 |
| ImmediateHandlerTest | 12 | 0 | 0 | 0 |
| PendingOverridesTest | 2 | 0 | 0 | 0 |
| RuleTableTest | 2 | 0 | 0 | 0 |
| UiTest | 1 | 0 | 0 | 0 |
| UpstreamHandlerTest | 7 | 0 | 0 | 0 |
| **Total** | **57** | **0** | **0** | **0** |

## Immediate-response verification

- Matched immediate requests return a native spoof action before any response callback exists. Tests assert no continueWith action was returned for successful immediate rules, missing files or exhausted capacity.
- Missing files/capacity failure produce a local no-store 502; the generated error message omits the private file path. Failure of native spoof itself drops rather than forwarding.
- Immediate Inline UTF-8/status/headers, explicit MIME and safe defaults, raw complete responses, live file changes/binary bytes, missing files, HEAD metadata/body and bodyless status validation.
- Invalid status/header/tunnel-method configuration is rejected. Unknown execution enum values in imported JSON are rejected rather than silently forwarding.
- Unmatched, disabled/global-off and non-Proxy traffic pass through. First upstream rule beats a later immediate rule.
- Synthetic responses are not modified after rule edits. Upstream responses use the saved request-stage rule once, despite later changes; duplicate callbacks are ignored. Unmatched in-flight requests cannot acquire newly added rules.
- Pending decision count, retained payload budget, duplicate IDs, monotonic expiry, single consumption and close cleanup are exercised without sleeps or real network I/O.
- Startup native-factory action validation accepts SPOOF_RESPONSE and rejects mismatched actions. These tests mock the factory; installed Burp compatibility still requires manual verification.
- Schema-1 JSON lacking execution metadata migrates to schema 2 with upstream mode, status 200 and empty headers; schema-2 immediate configuration round-trips, and duplicate/toggle retains its execution setting.
- Swing EDT Save/Discard persists/restores execution, status and headers while preserving the source-editor size and rule-row-height invariants.

The previous matching, response normalization, compression, binary/file/unreadable, cache scoping, project isolation, JSON safety, concurrency, logging and code-editor tests remain passing. The unreadable-file test passed with real POSIX permissions on this host. Other filesystems/privileged users can explicitly skip it; inspect future skip counts.

These tests exercise actual Java core/provider logic and mock Montoya native actions/messages. They establish that the extension chooses spoof, constructs the expected local response and never chooses upstream fallback for matched immediate failures. **They do not prove network suppression in a running Burp instance**, event ordering between different extensions or HTTP/2 wire serialization.

## Visual verification

Rendered via Xvfb using standard Swing Nimbus and a mocked Montoya UI:

- `target/ui-preview.png`: immediate execution selector, compact rule row and full-height source editor; visually inspected.
- `target/ui-preview-focus.png`: focus layout without sidebar/activity.

The actual source editor is rendered; Burp's native raw response editor/API are mocked. This is not a successful live Burp installation or browser integration test.

## Artifact verification

- Installable JAR: `target/ChangeTheWorld-0.2.0.jar` (1,756,357 bytes).
- SHA-256: `10473f8721803f8a1fd924b90051256faddcbd568e5ac58b756b4569a18ad9e8`; also in `target/ChangeTheWorld-0.2.0.jar.sha256`.
- ZIP contents inspected: entry point, new HTTP owner/adapters and relocated Gson/editor/theme/license resources present. Old ProxyHandler and bundled Montoya/JUnit/Mockito/Byte Buddy/original library packages absent.
- Entry point bytecode major 65 (Java 21).
- Standalone smoke against the shaded JAR passed schema-2 immediate config round-trip, configured status, UTF-8 body and unknown-mode rejection. Separate editor/tokenizer/theme/Gson smoke also passed and exited cleanly after editor cleanup. Neither smoke supplied a dependency classpath.
- Google Java Format and `git diff --check` passed.

Maven Shade reports duplicate library/application META-INF/MANIFEST.MF resources only; no overlapping classes. Mockito emits its expected bootstrap-classpath sharing warning. Neither warning prevents the successful build.

## Pending live integration

No live Burp/browser/networking tests were performed. The delayed/stopped upstream, zero HTTP request observed at the endpoint, HTTPS/DNS/TLS preparation, HTTP/1.1/2, SOCKS/upstream proxies, native project reopening and interaction with other extensions remain **Pending** in [MANUAL_TESTS.md](MANUAL_TESTS.md). Runtime capability checking is implemented, but no earliest compatible Burp release is claimed.
