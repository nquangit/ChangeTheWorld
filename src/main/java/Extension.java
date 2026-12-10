import burp.api.montoya.BurpExtension;
import burp.api.montoya.MontoyaApi;
import changetheworld.*;

/** Burp's discoverable entry point, retained from the PortSwigger starter. */
public class Extension implements BurpExtension {
  @Override
  public void initialize(MontoyaApi api) {
    api.extension().setName("ChangeTheWorld");
    try {
      OverrideHttpHandler.verifySpoofSupport();
    } catch (RuntimeException | LinkageError e) {
      api.logging()
          .logToError(
              "ChangeTheWorld requires a Burp version supporting Montoya 2026.7 response spoofing."
                  + " Update Burp and reload; no handlers were registered.");
      return;
    }
    Workspace workspace = new Workspace(api, api.scope()::isInScope);
    OverrideHttpHandler handler = new OverrideHttpHandler(workspace.engine, workspace.diagnostics);
    api.extension()
        .registerUnloadingHandler(
            () -> {
              handler.close();
              workspace.close();
            });
    api.http().registerHttpHandler(handler);
    workspace.start();
    api.logging()
        .logToOutput(
            "ChangeTheWorld 0.2.0 loaded — Proxy only; immediate rules suppress upstream requests,"
                + " response-mode rules wait for upstream.");
  }
}
