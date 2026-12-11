package changetheworld;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.contextmenu.*;
import java.awt.Component;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;

public final class TrafficMenu implements ContextMenuItemsProvider {
  private final Workspace work;
  private final MainPanel panel;
  private final RouterPanel router;
  private final CollectionsPanel offline;

  public TrafficMenu(Workspace work, MainPanel panel) {
    this(work, panel, null);
  }

  TrafficMenu(Workspace work, MainPanel panel, RouterPanel router) {
    this(work, panel, router, null);
  }

  TrafficMenu(Workspace work, MainPanel panel, RouterPanel router, CollectionsPanel offline) {
    this.work = work;
    this.panel = panel;
    this.router = router;
    this.offline = offline;
  }

  @Override
  public List<Component> provideMenuItems(ContextMenuEvent event) {
    HttpRequestResponse selected =
        event.selectedRequestResponses().stream()
            .findFirst()
            .orElseGet(
                () ->
                    event
                        .messageEditorRequestResponse()
                        .map(MessageEditorHttpRequestResponse::requestResponse)
                        .orElse(null));
    if (selected == null) return List.of();
    JMenu menu = new JMenu("ChangeTheWorld");
    JMenuItem create = new JMenuItem("Create Override");
    create.addActionListener(e -> prepare(selected, false));
    menu.add(create);
    JMenuItem export = new JMenuItem("Export Body and Create Local File Override…");
    export.setEnabled(selected.response() != null);
    export.addActionListener(e -> prepare(selected, true));
    menu.add(export);
    menu.addSeparator();
    JMenuItem test = new JMenuItem("Test rules against this request");
    test.addActionListener(e -> panel.testRequest(selected.request()));
    menu.add(test);
    if (offline != null) {
      menu.addSeparator();
      List<HttpRequestResponse> items =
          event.selectedRequestResponses().isEmpty()
              ? List.of(selected)
              : List.copyOf(event.selectedRequestResponses());
      JMenuItem add = new JMenuItem("Add to offline collection (" + items.size() + ")");
      add.addActionListener(e -> offline.add(items, "menu"));
      menu.add(add);
    }
    if (router != null) {
      menu.addSeparator();
      JMenuItem route = new JMenuItem("Route this host to…");
      route.addActionListener(e -> route(selected));
      menu.add(route);
    }
    return List.of(menu);
  }

  private void route(HttpRequestResponse selected) {
    try {
      var request = ResponseOverrides.request(selected.request());
      String target =
          JOptionPane.showInputDialog(
              panel,
              "Send all " + request.host() + " traffic to (e.g. https://uat.example.com:8443)",
              request.protocol() + "://" + request.host());
      if (target == null || target.isBlank()) return;
      var to = Router.parse(target);
      router.addRoute(
          Route.of(request.host() + " → " + to.host(), request.host(), to.protocol(), to.host(),
              to.port()));
    } catch (RuntimeException e) {
      panel.error("Could not add route: " + e.getMessage());
    }
  }

  private void prepare(HttpRequestResponse selected, boolean export) {
    // Proxy/body decompression is deliberately off the EDT.
    Path destination;
    if (export) {
      JFileChooser chooser = new JFileChooser();
      if (chooser.showSaveDialog(panel) != JFileChooser.APPROVE_OPTION) return;
      destination = chooser.getSelectedFile().toPath().toAbsolutePath();
      if (JOptionPane.showConfirmDialog(
              panel,
              "Write response body to this file (replace it if it exists)?",
              "ChangeTheWorld",
              JOptionPane.OK_CANCEL_OPTION)
          != JOptionPane.OK_OPTION) return;
    } else destination = null;
    work.background(
        () -> {
          try {
            var request = ResponseOverrides.request(selected.request());
            HttpResponse response = selected.response();
            byte[] body = response == null ? new byte[0] : BodyDecoder.decode(response);
            String ct =
                response == null
                    ? ""
                    : Objects.requireNonNullElse(response.headerValue("Content-Type"), "");
            if (destination != null) Files.write(destination, body);
            String inline = "";
            if (destination == null) {
              try {
                inline =
                    StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(body))
                        .toString();
              } catch (java.nio.charset.CharacterCodingException e) {
                throw new java.io.IOException(
                    "Body is not UTF-8 text. Use Export Body and Create Local File Override for"
                        + " binary content.");
              }
            }
            Rule rule = draft(request, destination, inline, ct);
            String rawSeed = null;
            if (destination == null && response != null) {
              int code = response.statusCode();
              if (code < 200 || Set.of(204, 205, 206, 304).contains(code)) code = 200;
              var source =
                  new Content.Response(
                      code,
                      code == response.statusCode() ? response.reasonPhrase() : "OK",
                      response.headers().stream()
                          .map(h -> new Content.Header(h.name(), h.value()))
                          .toList(),
                      new byte[0]);
              var replacement =
                  Content.replace(
                      rule,
                      new Rule.Request(
                          request.protocol(),
                          request.host(),
                          request.port(),
                          "GET",
                          request.path()),
                      source);
              StringBuilder seed =
                  new StringBuilder(
                      "HTTP/1.1 " + replacement.status() + " " + replacement.reason() + "\r\n");
              replacement
                  .headers()
                  .forEach(
                      h -> seed.append(h.name()).append(": ").append(h.value()).append("\r\n"));
              rawSeed = seed.append("\r\n").append(rule.content()).toString();
            }
            String seed = rawSeed;
            work.onEdt(() -> panel.newDraft(rule, seed));
          } catch (Exception e) {
            work.onEdt(() -> panel.error("Could not create override: " + e.getMessage()));
          }
        });
  }

  static Rule draft(Rule.Request request, Path destination, String inline, String contentType) {
    return new Rule(
        UUID.randomUUID(),
        true,
        "Override " + request.host(),
        request.protocol(),
        request.host(),
        Rule.HostMode.EXACT,
        Integer.toString(request.port()),
        request.method(),
        request.path(),
        Rule.PathMode.EXACT,
        true,
        List.of(),
        false,
        destination == null ? Rule.OverrideType.INLINE_BODY : Rule.OverrideType.LOCAL_FILE,
        inline,
        destination == null ? "" : destination.toString(),
        contentType,
        true,
        Rule.ExecutionMode.UPSTREAM_RESPONSE,
        200,
        "");
  }
}
