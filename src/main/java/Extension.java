import burp.api.montoya.BurpExtension;
import burp.api.montoya.MontoyaApi;
import changetheworld.*;

/** Burp's discoverable entry point, retained from the PortSwigger starter. */
public class Extension implements BurpExtension {
  @Override
  public void initialize(MontoyaApi api) {
    api.extension().setName("ChangeTheWorld");
    Workspace workspace = new Workspace(api);
    api.extension().registerUnloadingHandler(workspace::close);
    ProxyHandler handler = new ProxyHandler(workspace.engine, workspace.diagnostics);
    api.proxy().registerResponseHandler(handler);
    api.proxy().registerRequestHandler(handler);
    workspace.start();
    api.logging()
        .logToOutput(
            "ChangeTheWorld 0.1.2 loaded — Proxy responses only; upstream requests still occur.");
  }
}
