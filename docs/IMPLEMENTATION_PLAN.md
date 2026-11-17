# v0.1.0 implementation plan

Inspection: starter contains a default-package Montoya entry point, Java 21, Gradle Kotlin DSL, compile-only Montoya 2026.7 and PortSwigger guidance. No existing implementation or repository history. No applicable AGENTS.md. Initial starter committed before changes. User explicitly requires Maven, so migrate the build to pom.xml and preserve the extension entry point. Original starter is available in Git.

1. Implement immutable validated rules, ordered snapshots, bounded body providers, response correctness policy, project JSON configuration and Proxy adapter. Verify API against official 2026.7 Javadoc and actual artifact using javap. Compile and test core before first implementation milestone.
2. Build Swing master/detail interface and context menu; perform file/persistence work on bounded background executor. Add lifecycle cleanup and bounded diagnostics.
3. Add automated regression coverage and integration checklist; document policies, install/use/build instructions and JavaScript file workflow. Run Maven clean verify and inspect distributable for excluded Montoya classes. Commit validated milestones.

Confirmed Maven Central release metadata: 2026.7. Runtime dependency: Gson only, relocated inside shaded JAR. JUnit and Mockito are test-only.

## v0.2.0 follow-up — immediate request-stage responses

The user authorized implementing the researched native spoof API. Implemented an explicit per-rule execution mode, schema-1 migration, complete immediate metadata, local-error/no-upstream-fallback policy, one Proxy-filtered general HTTP owner, bounded request-stage decisions and unload cleanup. This supersedes the initial ProxyResponseHandler architecture because it cannot synthesize request-stage responses. Automated tests and shaded-JAR checks are recorded in TEST_RESULTS.md; live Burp networking checks remain pending in MANUAL_TESTS.md.
