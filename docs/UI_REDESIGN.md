# UI workflow redesign

The `feat/ui-workflow-redesign` branch improves the existing Swing UI. It keeps the
Mock, Router, Offline and Settings modules and the existing request processing,
persistence, keyboard shortcuts and draft/save behavior.

- Mock: create and manage rules next to the list; keep view controls together.
  Put response execution, source, status, headers and cache policy in Response.
  Keep request matching and conditions together, with a dedicated saved-rule test area.
- Router: manage routes next to their list. Group request scope separately from
  destination/header behavior and request transformations. Keep explicit live tests visible.
- Offline: separate collection/import controls from replay mode, options and DNS actions.
  Give filtering its own expanding row.
- Tables: fill the available width even when the final column is capped; use
  consistent row spacing and right-align numeric values and their headings.
- Actions: use the shared primary/secondary button styles, consistent panel margins,
  and Discard then Save at the bottom right of editors. Preserve Burp's theme.

Validation uses the existing headless suite, geometry regression checks at several
widths, and rendered Swing previews with mocked native Burp editors. Live Burp
integration remains a manual check. The user approved production preparation and
merging into the fork's main branch on 2026-12-18. Version 0.5.6 packages this UI
change. Contributions to `nquangit/ChangeTheWorld` still go through a PR for
upstream maintainer review and merge.

## Verification (2026-12-18)

- JDK 21 / Maven 3.9.16 on Windows: `mvn -B clean verify` with UI preview enabled
  and Burp's FlatLightLaf on the test classpath succeeded. 168 tests, 0 failures,
  0 errors; 1 POSIX file-permission test skipped because the filesystem lacks POSIX permissions.
- Swing previews inspected with FlatLightLaf and FlatDarkLaf at widths 1280 and 900.
  The native Burp HTTP editors are mocked in these previews. Transform cards keep
  their controls in view while their condition/action fields scroll horizontally.
- Geometry checks cover rule-column resizing, aligned numeric headings, workspace
  controls at widths 580 / 900 / 1280, compact transform cards, and editor focus.
- The shaded JAR contains `Extension.class`, the new UI helpers and relocated Gson;
  it excludes `burp/api/montoya/`.
- Live Burp checks in `MANUAL_TESTS.md` remain pending.
