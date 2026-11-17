# Montoya integration used here (2026.7)

```java
// One handler owns both modes; filter toolSource to ToolType.PROXY in every callback.
api.http().registerHttpHandler(handler);
api.userInterface().registerSuiteTab("ChangeTheWorld", panel);
api.userInterface().registerContextMenuItemsProvider(provider);
api.userInterface().createHttpResponseEditor();
api.persistence().extensionData().setString("changetheworld.config.v1", schema2Json);
api.extension().registerUnloadingHandler(() -> { handler.close(); workspace.close(); });
```

A request-stage immediate match returns `RequestToBeSentAction.spoof(response, request.annotations())`. An upstream match retains a bounded decision keyed by the general HTTP message ID and returns `RequestToBeSentAction.continueWith(request, request.annotations())`. Only the matching general response callback consumes that decision and applies the upstream replacement. Unmatched/synthetic/duplicate responses pass through; they never re-evaluate new rules.

v0.1.x used ProxyResponseHandler. Those Proxy request action interfaces do not expose spoof; the v0.2.0 general HttpHandler architecture avoids coupling the two callback families. See [ARCHITECTURE.md](ARCHITECTURE.md) for official sources, lifecycle, failure policies and bounds.
