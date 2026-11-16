# Montoya integration used here

Actual verified API patterns for 2026.7:

```java
api.proxy().registerResponseHandler(handler);
api.proxy().registerRequestHandler(handler);
api.userInterface().registerSuiteTab("ChangeTheWorld", panel);
api.userInterface().registerContextMenuItemsProvider(provider);
api.userInterface().createHttpResponseEditor();
api.persistence().extensionData().setString("changetheworld.config.v1", json);
api.extension().registerUnloadingHandler(workspace::close);
```

Use `ProxyResponseReceivedAction.continueWith(original)` during receive and apply replacements only in `handleResponseToBeSent`, returning `ProxyResponseToBeSentAction.continueWith(response)`. Do not modify both callbacks.

See [ARCHITECTURE.md](ARCHITECTURE.md) for official references and verification. The prior starter examples contained outdated overloads; the implementation and this document use signatures checked against the 2026.7 artifact.
