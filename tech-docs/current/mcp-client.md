# MCP client (connections)

Connections from an organization to MCP servers that providers host (Linear, Notion, Google, a custom URL). The hosted agent uses their tools. Design history and library choices: [#122](https://github.com/pumpupai/monorepo/issues/122).

## Model

`domain.integration.McpConnection`, one document per connection, shared by the org: `label` (a unique slug, and the prefix of its tool names), `provider` (null for a custom URL), `mcpUrl`, `status` (`PENDING` | `ACTIVE` | `REAUTH_REQUIRED`), and its sealed `auth`: `OAuth` (the client `registration` made for it plus the `grant`, access and refresh token), `Registering` (an OAuth connect before its client is registered), `StaticHeader` (name and value) or `None`, stored with its full class name in `_class`, so renaming or moving an arm needs a migration. Secrets, tokens and the header value are encrypted with CSFLE.

The provider list (key, name, URL, icon) is static code in the backend, `core.integration.McpProviders`. The SPA gets it from `mcpConnections.providers` (HTTP-cached, `rpc-fe-be.md`); the assistant's prompt lists it too.

## Connect flow

1. `mcpConnections.connectStart` → `McpConnectionService.startConnect` inserts a `PENDING` row and registers an OAuth client. Any failure deletes the row.
2. Registration takes one of two paths. A URL that a pre-registered client serves (below) registers from config. Any other URL is probed with a real MCP `initialize` request for its auth challenge (some servers answer a bodiless POST with 400), then registered by CIMD if the provider supports it, else by DCR (upstream's `DelegatingMcpOAuth2ClientManager`). A failure is sent to PostHog as `mcp:connection_connect_failed`.
3. The endpoint builds the consent request (PKCE, `state`, `resource`), keeps it in memory by `state`, and returns the row's id and the provider URL. The SPA opens the URL in a popup (`consentPopup.ts`): the popup opens on the click, before the RPC answers, so the browser does not block it.
4. The browser comes back with no session to `/authorize/oauth2/code/{id}` (`auth.md`). Spring matches by `state`, exchanges the code and saves the grant; the row becomes `ACTIVE`. `ConnectLandingController` then redirects the popup to `/connect/done`, which closes it, or shows the error of a denied consent. A consent started from the project page leaves `{connectionId, projectId}` in `localStorage` (`consentPopup.ts`), and the landing adds the connection to that project with `projects.addConnection` before it closes. The opener learns the result from the `McpConnections` nudge (`rpc-fe-be.md`), not from the popup. The RFC 9207 `iss` check on the callback is off (`AuthConfig`): our registrations carry no issuer, so a server that sends `iss` would fail.

Authorization server discovery reads the RFC 8414 document before OIDC discovery, as the MCP spec requires; Spring reads OIDC first, and Clerk's and getprospect's OIDC documents break registration. We shadow Spring Security's `ClientRegistrations` (one change, marked `PUMPUP`, pinned to 7.1.2 by `ClientRegistrationsShadowTest`) until [spring-security#20022](https://github.com/spring-projects/spring-security/issues/20022) lands. Unlike upstream's OIDC-first order, a bad RFC 8414 document now stops discovery (`known-issues.md`).

`reconnect` keeps the registration and asks for a new consent. `disconnect` deletes the row; it is refused with a 409 that names the projects while a project binds the connection (`ProjectService.requireConnectionUnused`). Nothing is revoked at the provider.

Token refresh is Spring's (`mcpConnectionClientManager`) and works on any thread, only when a call needs a token. It sends `resource`, as the code exchange does. The token customizer is `synchronized` (one per cached client, so one per connection), so a rotated refresh token is used once. An `invalid_grant` or `invalid_target` clears the grant and sets `REAUTH_REQUIRED`.

`McpConnectionAuthorizedClientService` is the only writer of `status`. A real change publishes `McpConnectionReauthRequired` (the admins' `org-events` notice, `notifications.md`) or `McpConnectionActivated` (auto-resume, below).

## API-key and no-auth connections

For servers that take an API key, or no auth (open, or a key in the URL). `connectWithHeader` and `connectWithoutAuth` send one `initialize` and insert the row `ACTIVE` only on a 2xx; there is no consent. A later 401 on an API-key connection is refused authorization, as for OAuth, and sets `REAUTH_REQUIRED`; on a no-auth connection it is a tool error, and a changed server is deleted and added again. For an API-key connection the admin's reconnect replaces the header (`replaceHeader`, same test, evicts the cached client). The header value never goes on the wire to the SPA. A header is never an org secret, because org secrets reach the Bash sandbox (the Slack token does, as an exception below).

## Pre-registered clients

A provider with no CIMD or DCR (Google, HubSpot, Slack, GitHub, Asana) uses an OAuth app we register: `app.mcp.clients.<key>` (`McpClientsProps`), with the client id and secret, how the token request sends the secret, the endpoints, and the servers it covers. The backend matches on the MCP URL, so `McpProviders` must repeat each URL exactly; a mismatch falls through to CIMD / DCR and fails. On `k8s`, pre-registered clients route callbacks through the Control Plane relay (`https://cloud.pumpup.com/authorize/oauth2/code/{clientKey}`) so new tenant subdomains need no vendor console edits: `McpClientOAuthConfig` prefixes `state` with `<slug>.`, the Control Plane's `OAuthCallbackRelayController` redirects `302` to the tenant subdomain, and `OAuthRelayRequestFilter` rewrites the incoming `requestURL` back to `https://cloud.pumpup.com/...` before Spring's `OAuth2AuthorizationCodeGrantFilter` exchanges the code. Local dev uses the ngrok origin directly. The apps are click-ops in each vendor's developer portal.

- HubSpot: the access (CRM objects) is set on the MCP auth app, so we send no scopes.
- Slack: user-token scopes, plus `search:read` for the CLI below. Connections made before it was added must reconnect to search.
- Asana: distribution is set to any workspace; an Enterprise org that uses App Management must allow the app first.

Google: Gmail, Drive, Docs, Sheets, Slides, Calendar and Contacts are each their own connection. The OAuth clients live in each environment's GCP project (click-ops). A project in testing mode expires refresh tokens after 7 days.

## Code map

- `infra.auth.oauth2client` — Spring's registration and authorized-client stores over the document, and `LenientMcpMetadataDiscoveryService` (upstream's discovery is stricter than some providers allow).
- `infra.config.McpClientOAuthConfig` — the wiring, on mcp-security (a 0.2.0 snapshot, for its `resource` fixes on refresh and consent and the CIMD-then-DCR manager). Every URL the library fetches (discovery, issuer, endpoints, DCR) must pass `McpUrls`' public-https rule (`mcpUrlValidator`): a provider's metadata could otherwise point us into our network. Probe, discovery and DCR use one JDK-backed `RestClient`, because HttpComponents rejects the long header lines some providers send.
- `core.integration.McpConnectionService`, `McpUrls` (public https only); `io.rpc.McpConnectionsEndpoint`; `io.rest.ConnectLandingController`.

The client id and redirect URI carry the server's public origin, so a registration belongs to one environment. Local dev runs behind the ngrok tunnel.

## Project binding and agent use

`Project.mcpConnections` holds the bound ids, shared by every agent of the project. Binding bumps the project version. There are two ways in, both through `ProjectService.updateMcpConnections`: the assistant (`ProjectBuildTools.updateProjectConnections`, the whole set) and the owner on the project's Connections page (`projects.addConnection` / `projects.removeConnection`, one id). The project page's picker binds an API-key or no-auth connection when the connect returns, and an OAuth one only once its consent lands (step 4). The agent and the assistant get the tools of the bound connections behind tool search (`hosted-agent.md`, `assistant.md`).

**A bound connection is required.** One that is not `ACTIVE` (`PENDING` included; `McpConnectionService.findUnauthorizedConnections`) stops the project's runs and skips its schedule slots:

- **Stop** — `McpExceptions.ConnectionsUnauthorizedException` ends the turn: from `loadTools` at turn start when a bound connection is not `ACTIVE` or is refused authorization (any 401, or a 403 `insufficient_scope` with a `WWW-Authenticate` challenge; any other 403 is a tool error), and from a tool call refused mid-turn, before the model can act on it. Both mark the connection `REAUTH_REQUIRED`. The assistant marks it too, but skips it at load (`loadTools(project, true)`) and gets the mid-turn refusal as a tool error. The run loop does not retry it and stops the run CANCELLED with `autoResume` set and a reason naming the connections (`run-orchestration.md`). Each run stops on its own next use; runs on a human step or waiting are not touched until their next agent turn.
- **Auto-resume** — on `McpConnectionActivated`, `McpConnectionResumeService` resumes every `autoResume` run of each project that binds the connection, once all that project's bound connections are `ACTIVE`. Unbinding instead does not resume (`known-issues.md`).
- **Load failure** — any other failure to list a connection's tools (5xx, timeout, or a 4xx such as Superhuman's 415) throws `ConnectionsFailedException`, naming each connection with its root cause. The run loop retries the turn and ends the run ERROR (`run-orchestration.md`); the connection stays `ACTIVE`. The SDK gives no HTTP status (only a message string), so a 4xx that will never pass is retried like a 5xx (`draft-issues/mcp-java-sdk-transport-exception-status.md`). Each failure logs at ERROR, so GCP Error Reporting notifies us; this is the only signal from the assistant, which leaves the connection out.

Every MCP request sends a bare `Content-Type: application/json`, replacing the SDK's `; charset=utf-8`, which Superhuman refuses with a 415.

## Slack through the sandbox CLI (#250)

Stopgap until our Slack app is in the Slack Marketplace: `mcp.slack.com` refuses other workspaces' `initialize`, but their tokens work on the Web API. The connection stays the facade for connect, storage and reauth; `loadTools` skips it, so it gives no MCP tools to the agent or the assistant. Each turn `McpConnectionToolsService.findSlackToken` gets the bound Slack connection's token through `mcpConnectionClientManager` and the agent gets it as the sandbox secret `SLACKCLI_TOKEN`, read by `slackcli` in the image (`secrets.md`, `hosted-agent.md`). A refused token marks it `REAUTH_REQUIRED` and stops the run, as above. The token is a user token: agents act as the admin who connected. Code is tagged `[tmp slack]`; delete it once listed.

## SPA

- **Add connection picker** (`ui/common/mcp/ConnectPickerModal`), shared by both pages: one search over the provider directory, plus a custom URL form with OAuth, API key (header name and value) or no auth. On the project page it also lists the workspace's live connections to attach, and binds each new connection to the project with `projects.addConnection`.
- **Project page** `/projects/:id/connections` — the one place to manage a project's connections. The owner attaches a workspace connection and removes a bound one. Only an admin sees the directory and the custom form, and can retry a connection that is not live.
- **Settings** `/settings/mcp` (`McpConnectionsScreen`) — the admin's view of the workspace: any role reads, admins add, reconnect and disconnect.
- `useReconnect` is the retry both pages share: a new consent for OAuth, a new header for an API key.

A connection that goes `ACTIVE` reaches open tabs through the nudge. One that goes `REAUTH_REQUIRED` does not (`known-issues.md`).

## Not verified

Google Drive, Sheets, Slides and Calendar have not been run. HubSpot (on a developer test account), Slack, GitHub and Asana have been connected and called once locally; their token refresh has not run. `slackcli` has listed and read channels locally; search with `search:read`, posting and gVisor have not run. Skipped edge cases: `known-issues.md`.
