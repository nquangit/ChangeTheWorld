# Automated verification — v0.1.2

Date: 2026-11-16 (UTC+07:00).

Environment: Linux WSL2, OpenJDK 21.0.7, Apache Maven 3.9.12. Montoya 2026.7. Runtime libraries: relocated Gson 2.13.2 and RSyntaxTextArea 4.0.1. Tests: JUnit 5.13.4 / Mockito 5.20.0.

## Build

```sh
xvfb-run -a mvn -o -B -Dmaven.repo.local=/tmp/changetheworld-m2 -Dctw.uiPreview=true clean verify
```

**BUILD SUCCESS.** 13 production and 7 test source files compiled for Java 21. The full local log is `target/build-verification.log`; machine-readable reports are in `target/surefire-reports/`. Normal `mvn clean verify` runs without an X server; the optional preview property needs a display. The focused rule-table/workspace regression tests also passed in a headless run.

| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| CodeEditorTest | 5 | 0 | 0 | 0 |
| ConfigurationSafetyTest | 1 | 0 | 0 | 0 |
| ContentTest | 7 | 0 | 0 | 0 |
| CoreTest | 13 | 0 | 0 | 0 |
| ProxyHandlerTest | 7 | 0 | 0 | 0 |
| RuleTableTest | 2 | 0 | 0 | 0 |
| UiTest | 1 | 0 | 0 | 0 |
| **Total** | **36** | **0** | **0** | **0** |

Existing core tests cover exact/regex matching, priority/disabled/scope/query behavior, concurrent snapshots, inline/binary/live file replacement, missing/unreadable/oversized files, raw validation and response header correctness, special statuses, request cache scoping, project persistence, strict JSON, bounded diagnostics and original-response fail-open behavior.

New source-editor tests exercise real RSyntaxTextArea widgets on the EDT: language detection, gutter/current-line/folding configuration, literal find/replace, regex capture groups, single replacement, atomic undo, invalid regex preserving content, bounded match decoration and explicit cleanup of folding/parser/caret resources. Workspace tests verify draft Save/global enable, a source-editor height over 580 pixels at 1440×900 and focus mode reclaiming more than 200 pixels of width from the rule sidebar.

The unreadable-file test passed with real POSIX permissions on this host. Other filesystems/privileged users may explicitly skip it; check future skip counts.

## Rule rendering regression

The workspace test first reproduced clipped labels by applying a 20-pixel row height after constructing the panel; it failed before the fix. It now verifies that all four rendered labels have enough height for their font metrics. Additional tests reset global and per-row heights to 16/20/24, change the row margin, refresh the UI and model, and scale fonts through 12/18/28 points before returning to 12. All pass with the font-aware minimum and live renderer font synchronization.

## Visual verification

The real Swing workspace and source editor were rendered through Xvfb and visually inspected:

- `target/ui-preview.png`: normal layout after simulating the theme row-height reset, with readable four-line rules and a large inline editor.
- `target/ui-preview-focus.png`: Focus editor, with the sidebar and activity hidden.

These use a standard Swing Nimbus look-and-feel, sample source and a mocked Montoya API/native raw response editor. Burp applies its own theme at runtime. This is **not** a live Burp installation/browser test.

## Artifact verification

- Installable JAR: `target/ChangeTheWorld-0.1.2.jar` (1,744,923 bytes).
- SHA-256: `8a1a0c94b731f129be596bbc7961d16c1d48a43a5d5211509a71e0e0aff72b6d`; also written to `target/ChangeTheWorld-0.1.2.jar.sha256`.
- Inspected ZIP: entry point, relocated Gson/RSyntaxTextArea and light/dark theme resources present. Montoya/JUnit/Mockito/Byte Buddy and original library packages absent. Bundled library license resources retained.
- Entry point bytecode major 65 (Java 21).
- Standalone smoke against the shaded JAR passed and its JVM exited normally after editor cleanup: actual relocated JavaScript tokenizer recognizes a reserved word, editor gutter/theme resources load, and Gson configuration round-trips. No dependency classpath was supplied.
- Google Java Format and `git diff --check` passed.

Maven Shade reports only duplicate application/library `META-INF/MANIFEST.MF` resources, without overlapping classes. Mockito emits the expected bootstrap-classpath sharing warning; the build/test result is successful.

## Manual integration

New live Burp/browser/SOCKS/upstream-proxy checks were not performed. UI behavior under Burp's light/dark themes and native raw-editor interactions remain pending in [MANUAL_TESTS.md](MANUAL_TESTS.md). The storage schema and Proxy override engine are unchanged by this UI update.
