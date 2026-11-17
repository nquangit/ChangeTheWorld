# Changelog

## 0.2.0 — 2026-11-17

- Added per-rule Respond immediately execution through Montoya's native request-stage spoof action: matching HTTP requests are suppressed without a helper server or extra port.
- Added configurable immediate Inline/File status and response headers, with explicit MIME defaults; Raw HTTP retains complete message editing.
- Immediate failures return a generic local no-store 502, with no upstream fallback; if native response construction fails, drop rather than leak the request.
- Centralized both execution modes in one HttpHandler filtered strictly to Proxy traffic. Response-mode decisions are captured at request time and consumed once using documented HTTP message IDs, avoiding cross-API callback ordering and duplicate processing.
- Bounded pending decisions by count, retained payload estimate and TTL; clear on unload.
- Migrated schema 1 to schema 2 while retaining old rules in upstream mode and the existing project storage key. Added a startup native-factory capability check.
- Added immediate content/action, migration, failure, resource-bound and in-flight rule-edit regressions. Live Burp networking tests remain pending.

## 0.1.2 — 2026-11-16

- Fixed overlapping/clipped rule text after Burp applies single-line table theme defaults.
- Enforced a font-aware minimum row height for all four rule lines, including per-row theme overrides and font/row-margin changes.
- Rule renderers now follow the table's current font, including larger UI fonts.
- Added regression coverage that first reproduced the clipping, then verified row sizing after theme resets, UI refresh and font scaling.

## 0.1.1 — 2026-11-16

- Redesigned the workspace around Response and Match & options tabs, reclaiming code editing height.
- Compact multi-line rule rows, grouped Actions/Options menus, collapsible rules/activity and a Focus editor toggle.
- Added privately bundled RSyntaxTextArea 4.0.1 for line numbers, syntax colors, folding, bracket/current-line highlights, language/theme selection, font zoom and wrap.
- Added inline find/replace with case/whole-word/regex options, bounded match highlights, regex groups, size-checked Replace all and undo.
- Added save/search keyboard shortcuts and source-editor/layout regression tests; retained native Burp raw HTTP editing and schema 1 project compatibility.

## 0.1.0 — 2026-11-16

- Initial ChangeTheWorld release using Java 21, Maven and Montoya 2026.7.
- Proxy response overrides applied once through the native to-be-sent callback, with original upstream routing preserved.
- Ordered exact/regex rules; global and per-rule enable switches; add/edit/delete/duplicate/reorder controls.
- Inline UTF-8, live local/binary file and validated raw HTTP response replacements.
- Traffic context menu drafts and bounded decoded response-body export linked to Local File rules.
- Swing management tab, native raw response editor, Save/Discard, bounded diagnostics and successful hit counts.
- Response header normalization, conservative HEAD/special-status policy and optional scoped cache disabling.
- Versioned project JSON persistence/import/export with memory/temporary-project fallback.
- Automated core/adapter/Swing tests and explicit pending manual browser/proxy integration checklist.

The original request still reaches upstream. This release does not provide an offline mock server, other-tool interception or Brotli export decoding. Real Burp/SOCKS/upstream-proxy integration has not yet been manually verified.
