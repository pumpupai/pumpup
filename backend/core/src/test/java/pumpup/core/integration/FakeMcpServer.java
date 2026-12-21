package pumpup.core.integration;

import module java.base;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

/// A localhost MCP server for the connect flow: a bearer challenge on `/mcp` (400 to a bodiless POST, as Apollo),
/// RFC 9728 + RFC 8414 metadata naming itself as the authorization server, an invalid OIDC document beside it (as
/// Clerk), CIMD or DCR by flag, and `/open` for a server without auth. With
/// [#token] as the bearer, `/mcp` and the bare origin speak JSON-RPC: `initialize`, `tools/list` (`echo`, `ping`,
/// `create_issue`, `list_issues`), `tools/call`.
public final class FakeMcpServer implements AutoCloseable {

  static final JsonMapper JSON = JsonMapper.builder().build();
  /// `list_issues`'s result text: a JSON array, as Linear returns one.
  public static final String LIST_ISSUES = """
      [{"id":"LIN-1","title":"Bug"},{"id":"LIN-2","title":"Feature"}]""";

  final HttpServer server;
  public final String origin;
  /// Advertises `client_id_metadata_document_supported`; false → the DCR path hits `/register`.
  public boolean cimd = true;
  /// False → the challenge names no resource metadata and no document is served (nothing to discover).
  public boolean publishMetadata = true;
  /// Bodies posted to `/register`.
  public final List<String> registrations = new ArrayList<>();
  /// The access token `/mcp` accepts; any other bearer gets the challenge.
  public volatile String token = "access-1";
  /// False → a refused bearer gets a 401 with no `WWW-Authenticate`.
  public volatile boolean challenge = true;
  /// True → `tools/list` answers HTTP 500.
  public volatile boolean failListing = false;
  /// True → a JSON-RPC POST whose `Content-Type` is not exactly `application/json` gets 415, as Superhuman.
  public volatile boolean strictContentType = false;
  /// JSON-RPC methods received on `/mcp`, `tools/call` as `tools/call:<tool>`.
  public final List<String> calls = new CopyOnWriteArrayList<>();

  public FakeMcpServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    origin = "http://localhost:%d".formatted(server.getAddress().getPort());
    server.createContext("/", this::handle);
    server.start();
  }

  public String mcpUrl() {
    return origin + "/mcp";
  }

  private void handle(HttpExchange ex) throws IOException {
    var path = ex.getRequestURI().getPath();
    var metadataUrl = "%s/.well-known/oauth-protected-resource/mcp".formatted(origin);
    var authorized = "Bearer %s".formatted(token).equals(ex.getRequestHeaders().getFirst("Authorization"));
    switch (path) {
      // a server at the bare origin, as Featurebase
      case String p when (p.equals("/mcp") || p.equals("/")) && authorized -> runJsonRpc(ex);
      case String p when p.equals("/mcp") && ex.getRequestBody().readAllBytes().length == 0 -> send(ex, 400, "");
      case String p when p.equals("/mcp") && !challenge -> send(ex, 401, "");
      case "/mcp" -> {
        var challenge = publishMetadata
            ? "Bearer realm=\"mcp\", resource_metadata=\"%s\", scope=\"read\"".formatted(metadataUrl)
            : "Bearer realm=\"mcp\"";
        ex.getResponseHeaders().add("WWW-Authenticate", challenge);
        send(ex, 401, "");
      }
      case "/open" -> send(ex, 200, "{}");
      case "/.well-known/oauth-protected-resource/mcp" -> send(ex, publishMetadata ? 200 : 404, """
          {"resource":"%s","authorization_servers":["%s"],"scopes_supported":["read"]}""".formatted(mcpUrl(), origin));
      case "/.well-known/oauth-authorization-server" -> send(ex, publishMetadata ? 200 : 404, """
          {"issuer":"%1$s","authorization_endpoint":"%1$s/authorize","token_endpoint":"%1$s/token",
           "registration_endpoint":"%1$s/register","response_types_supported":["code"],
           "client_id_metadata_document_supported":%2$s}""".formatted(origin, cimd));
      // no `registration_endpoint`, no `jwks_uri`: only RFC 8414-first discovery gets past it
      case "/.well-known/openid-configuration" -> send(ex, 200, """
          {"issuer":"%1$s","authorization_endpoint":"%1$s/authorize","token_endpoint":"%1$s/token"}"""
          .formatted(origin));
      case "/register" -> {
        registrations.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        send(ex, 201, """
            {"client_id":"dcr-client","grant_types":["authorization_code","refresh_token"],
             "token_endpoint_auth_method":"none"}""");
      }
      // [tmp slack] every refresh is refused, as a revoked grant (pumpupai/monorepo#250)
      case "/token" -> send(ex, 400, "{\"error\":\"invalid_grant\"}");
      default -> send(ex, 404, "");
    }
  }

  /// One JSON-RPC message: a notification gets 202, a request its result; a GET (the SSE stream) is refused.
  private void runJsonRpc(HttpExchange ex) throws IOException {
    if (!ex.getRequestMethod().equals("POST")) {
      send(ex, 405, "");
      return;
    }
    if (strictContentType && !"application/json".equals(ex.getRequestHeaders().getFirst("Content-Type"))) {
      send(ex, 415, "");
      return;
    }
    var message = JSON.readTree(ex.getRequestBody());
    var method = message.path("method").asString();
    var params = message.path("params");
    calls.add(method.equals("tools/call") ? "tools/call:%s".formatted(params.path("name").asString()) : method);
    if (!message.has("id")) {
      send(ex, 202, "");
      return;
    }
    if (method.equals("tools/list") && failListing) {
      send(ex, 500, "");
      return;
    }
    var result = switch (method) {
      case "initialize" -> """
          {"protocolVersion":"%s","capabilities":{"tools":{}},"serverInfo":{"name":"fake","version":"1"}}"""
          .formatted(params.path("protocolVersion").asString());
      case "tools/list" -> """
          {"tools":[
            {"name":"echo","description":"Echo the given text back","inputSchema":{"type":"object",
             "properties":{"text":{"type":"string"}},"required":["text"]}},
            {"name":"ping","description":"Check the server is up","inputSchema":{"type":"object"}},
            {"name":"create_issue","description":"Open a new ticket","inputSchema":{"type":"object"}},
            {"name":"list_issues","description":"All open tickets","inputSchema":{"type":"object"}}]}""";
      case String m when m.equals("tools/call") && params.path("name").asString().equals("list_issues") -> """
          {"content":[{"type":"text","text":%s}],"isError":false}"""
          .formatted(JSON.writeValueAsString(LIST_ISSUES));
      case "tools/call" -> """
          {"content":[{"type":"text","text":%s}],"isError":false}"""
          .formatted(JSON.writeValueAsString(params.path("arguments").path("text").asString("pong")));
      default -> "{}";
    };
    send(ex, 200, """
        {"jsonrpc":"2.0","id":%s,"result":%s}""".formatted(message.get("id"), result));
  }

  private static void send(HttpExchange ex, int status, String body) throws IOException {
    var bytes = body.getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().add("Content-Type", "application/json");
    ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    ex.getResponseBody().write(bytes);
    ex.close();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
