# Development instructions

ChangeTheWorld is a Java 21 / Maven / Montoya 2026.7 Burp extension. `pom.xml` is the sole active build. Run `mvn test` or `mvn clean verify`; load `target/ChangeTheWorld-0.2.0.jar`.

Entry point: `src/main/java/Extension.java`. Implementation: `src/main/java/changetheworld/`. Follow README, docs/ARCHITECTURE.md and docs/DEVELOPMENT.md. Preserve Proxy-only scope, immutable request-stage decisions, bounded I/O, upstream-mode fail-open and immediate-mode local-error/no-upstream-fallback behavior. No listeners, local redirects, additional outbound requests, global preferences for project data, arbitrary scripts or legacy APIs. Do not perform application disk I/O on Swing's EDT. Unload must stop resources.

Verify API signatures against the actual Montoya artifact and official documentation. Starter documentation under docs/resources.md and docs/bapp-store-requirements.md remains useful context. The original Gradle starter is preserved in Git; the user explicitly requested Maven.
