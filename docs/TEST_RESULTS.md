# Automated verification — v0.1.0

Date: 2026-11-16 (Asia/Bangkok / UTC+07:00).

Environment: Linux WSL2, OpenJDK 21.0.7, Apache Maven 3.9.12. Montoya 2026.7 was verified as Maven Central's latest release and checked against official Javadoc and actual dependency signatures. Runtime library: relocated Gson 2.13.2. Tests: JUnit 5.13.4 / Mockito 5.20.0.

## Build

Initial online build resolved Maven Central plugins/dependencies. Final verification:

```sh
mvn -o -B -Dmaven.repo.local=/tmp/changetheworld-m2 clean verify
```

**BUILD SUCCESS.** 12 production source files and 5 test source files compiled for Java 21. The full local build log is `target/build-verification.log`; machine-readable test reports are in `target/surefire-reports/` (ignored build artifacts).

| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| ConfigurationSafetyTest | 1 | 0 | 0 | 0 |
| ContentTest | 7 | 0 | 0 | 0 |
| CoreTest | 13 | 0 | 0 | 0 |
| ProxyHandlerTest | 7 | 0 | 0 | 0 |
| UiTest | 1 | 0 | 0 | 0 |
| **Total** | **29** | **0** | **0** | **0** |

Coverage includes exact/regex host and path matching, protocol/method/port scope, query handling, disabled/global states and priority; concurrent snapshot evaluation; UTF-8 replacement and charset normalization; binary/local file edits, missing/non-regular/unreadable/oversized files; raw status/header validation and body preservation; encoding/length/hop-by-hop/cache normalization and HEAD/special-status policy; scoped request cache handling; native response adapter single lifecycle and fail-open behavior; project JSON round-trip/isolation; strict/deep/trailing JSON rejection; query-redacted bounded logs; Swing draft Save and global enable behavior on the EDT.

The unreadable-file test exercised real POSIX permissions and passed on this host. On filesystems without POSIX permissions or with privileged permission bypass it explicitly skips, so future users must check their reported skip count. Native Montoya behavior is mocked: actual Burp framing, GUI integration, SOCKS/upstream proxy routing and project reopening remain unverified.

## Artifact verification

- Installable JAR: `target/ChangeTheWorld-0.1.0.jar` (352,582 bytes).
- SHA-256: `ee383b1e88c3fc05a48c7113f3fc42202c13f5a11d998c9c6e258efe821f982c`. Also written to `target/ChangeTheWorld-0.1.0.jar.sha256`.
- ZIP contents inspected: `Extension.class` and private relocated Gson present; no bundled Montoya, JUnit, Mockito, Byte Buddy, original Gson package or Error Prone annotations.
- Entry point bytecode major version 65 (Java 21).
- Standalone smoke against **the shaded JAR** passed UTF-8 configuration round-trip and exact matching without a dependency classpath. This verifies bundled Gson relocation at runtime.
- Source formatting checked with Google Java Format 1.28.0; `git diff --check` passed.

Maven Shade emitted the standard duplicate `META-INF/MANIFEST.MF` resource warning for the application and Gson. It reported no overlapping classes. The JDK printed Mockito's expected bootstrap-classpath sharing warning during tests; neither warning was a test/build failure.

## Manual verification

No manual Burp/browser/SOCKS/upstream-proxy integration tests were performed. All remain **Pending** in [MANUAL_TESTS.md](MANUAL_TESTS.md). Automated UI tests use mocked native editors and must not be described as a successful live Burp installation.
