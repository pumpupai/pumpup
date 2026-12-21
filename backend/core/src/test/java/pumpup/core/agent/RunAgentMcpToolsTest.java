package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import tools.jackson.databind.json.JsonMapper;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.RunAgentServiceTest.ScriptedChatModel;
import pumpup.core.integration.FakeMcpServer;
import pumpup.core.integration.McpExceptions.ConnectionsFailedException;
import pumpup.core.integration.McpExceptions.ConnectionsUnauthorizedException;
import pumpup.core.integration.McpConnectionService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.integration.Secret;
import pumpup.domain.integration.SecretRepository;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.oauth2client.McpConnectionAuthorizedClientService;
import pumpup.infra.auth.oauth2client.McpConnectionRegistrationRepository;
import pumpup.infra.config.properties.AgentProps;

import static org.junit.jupiter.api.Assertions.*;
import static pumpup.core.agent.RunAgentServiceTest.*;

/// Agent turns over an agent bound to an `ACTIVE` MCP connection on a fake server: its tools stay hidden
/// until `toolSearchTool` finds them or the agent lists them, then stay declared for the run, and a called one
/// joins the agent's list; each result is saved under the run's `results/` and given whole when short; the tool list is
/// fetched once;
/// an unauthorized connection (not `ACTIVE`, or a token or header key refused at load or mid-turn) fails the turn
/// before the model can act, and so does a server down at listing.
@Import(RunAgentServiceTest.ScriptedModel.class)
class RunAgentMcpToolsTest extends BaseIntegrationTest {

  static final JsonMapper JSON = JsonMapper.shared();
  static final List<String> OWN_TOOLS = List.of("listRunEvents", "recordAction", "WebFetch", "Read");

  @Autowired
  RunAgentService runAgentService;
  @Autowired
  ScriptedChatModel model;
  @Autowired
  RunService runService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  McpConnectionRepository mcpConnections;
  @Autowired
  McpConnectionRegistrationRepository registrations;
  @Autowired
  McpConnectionAuthorizedClientService authorizedClients;
  @Autowired
  AgentProps agentProps;
  @Autowired
  McpConnectionService mcpConnectionService;
  @Autowired
  SecretRepository secretRepository;

  FakeMcpServer mcp;
  Tenant tenant;
  McpConnection linear;
  Agent agent;
  Run run;

  /// A fake server, an `ACTIVE` connection with a grant for its token, a project bound to it, its agent and a run.
  @BeforeEach
  void setUp() throws IOException {
    mcp = new FakeMcpServer();
    tenant = authAsAgent();
    linear = seedActive("linear");
    var bound = Project.create("Support", Project.DEFAULT_ICON, new ObjectId())
        .withMcpConnections(Set.of(linear.id()));
    var project = projectRepository.insert(bound);
    agent = agentRepository.insert(Agent.create(project.id(), "Triage"));
    run = runService.createRun(agent, "Bug 42", RunData.empty(), new Origin.ManualOrigin());
    model.prompts.clear();
    model.replies.clear();
    model.failures.set(0);
  }

  @AfterEach
  void tearDown() {
    mcp.close();
  }

  /// A registered connection on the fake server, flipped `ACTIVE` by saving a grant for its token.
  McpConnection seedActive(String label) {
    var access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, mcp.token, null,
        Instant.now().plusSeconds(3600));
    return seedActive(label, null, access, null);
  }

  /// A registered connection from `provider` on the fake server, flipped `ACTIVE` by saving a grant of `access`.
  McpConnection seedActive(String label, @Nullable String provider, OAuth2AccessToken access,
      @Nullable OAuth2RefreshToken refresh) {
    var inserted = mcpConnections.insert(
        McpConnection.createWithOAuth(label, provider, mcp.mcpUrl(), tenant.id()));
    var id = inserted.id().toHexString();
    var registration = ClientRegistration.withRegistrationId(id)
        .clientId("client-%s".formatted(id))
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(registrations.mkRedirectUri(id))
        .authorizationUri(mcp.origin + "/authorize")
        .tokenUri(mcp.origin + "/token")
        .build();
    registrations.save(registration, mcp.mcpUrl());
    var client = new OAuth2AuthorizedClient(registrations.findByRegistrationId(id), id, access, refresh);
    authorizedClients.saveAuthorizedClient(client, AuthUtils.getOrgSystemToken(tenant));
    return mcpConnections.findByIdThrow(inserted.id());
  }

  /// Round 1 offers our tools and `toolSearchTool` only; the found tool is declared from the next round on, calls
  /// through, and stays for the next turn, which lists no tools again. A JSON-array result is saved whole
  /// under `results/`.
  @Test
  void searchFindsAToolThatStaysForTheRun() throws IOException {
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
    model.replies.add(mkToolCall("linear_echo", "{\"text\":\"hello\"}"));
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"open tickets\"}"));
    model.replies.add(mkToolCall("linear_list_issues", "{}"));
    model.replies.add(new AssistantMessage("Echoed and listed."));

    runAgentService.turn(agent, run, null);

    assertEquals(5, model.prompts.size());
    var system = systemText(model.prompts.getFirst());
    assertTrue(system.contains("## Connected tools"), system);
    assertTrue(system.contains("- linear — %s".formatted(mcp.mcpUrl())), system);
    var round1 = toolNames(model.prompts.get(0));
    assertTrue(round1.containsAll(OWN_TOOLS), round1.toString());
    assertTrue(round1.contains("toolSearchTool"));
    assertFalse(round1.stream().anyMatch(n -> n.startsWith("linear_")), round1.toString());
    assertTrue(toolNames(model.prompts.get(1)).contains("linear_echo"));
    var round3 = toolNames(model.prompts.get(2));
    assertTrue(round3.contains("linear_echo"), "kept after the round that found it: " + round3);
    assertTrue(round3.containsAll(OWN_TOOLS));
    var preview = toolResponseData(model.prompts.get(2));
    assertTrue(preview.contains("\"path\":\"results/linear_echo_1.json\""), preview);
    assertTrue(preview.contains("hello"), preview);
    assertTrue(mcp.calls.contains("tools/call:echo"), mcp.calls.toString());

    // the short array result: the model gets it whole with its path, the file holds it too; seq is run-wide
    var listed = JSON.readTree(toolResponseData(model.prompts.get(4)));
    assertEquals("results/linear_list_issues_2.json", listed.path("path").asString());
    assertEquals(JSON.readTree(FakeMcpServer.LIST_ISSUES), listed.path("result"));
    var file = Path.of(agentProps.sandbox().workspacePath()).resolve(run.id().toString())
        .resolve(listed.path("path").asString());
    assertEquals(JSON.readTree(FakeMcpServer.LIST_ISSUES), JSON.readTree(Files.readString(file)));

    // next turn: found tools declared from round 1, the cached tool list reused
    runAgentService.turn(agent, run, null);
    assertTrue(toolNames(model.prompts.get(5)).contains("linear_echo"));
    assertEquals(1, Collections.frequency(mcp.calls, "tools/list"), mcp.calls.toString());
  }

  /// An agent's listed tools are declared from round 1, with no search; a name not bound is skipped.
  @Test
  void listedToolsAreDeclaredFromTheFirstRound() {
    var tools = new LinkedHashSet<>(List.of("linear_list_issues", "github_search", "linear_echo"));
    var listing = agentRepository.save(agent.withMcpTools(tools));
    model.replies.add(mkToolCall("linear_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Echoed."));

    runAgentService.turn(listing, run, null);

    var round1 = toolNames(model.prompts.getFirst());
    var linearTools = round1.stream().filter(n -> n.startsWith("linear_")).toList();
    assertEquals(List.of("linear_list_issues", "linear_echo"), linearTools);
    assertFalse(round1.contains("github_search"), round1.toString());
    assertTrue(mcp.calls.contains("tools/call:echo"), mcp.calls.toString());
  }

  /// The run's next turn declares the tools found in this one in the same order, though the agent's list now holds
  /// them sorted, so the cached prefix still matches.
  @Test
  void nextTurnKeepsTheFoundOrder() {
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"open tickets\"}"));
    model.replies.add(mkToolCall("linear_list_issues", "{}"));
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
    model.replies.add(mkToolCall("linear_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Listed and echoed."));
    model.replies.add(new AssistantMessage("Done."));

    runAgentService.turn(agent, run, null);
    var reloaded = agentRepository.findByIdThrow(agent.id());
    runAgentService.turn(reloaded, run, null);

    // the searches find more than the two called, in an order the sorted list does not keep
    assertEquals(List.of("linear_echo", "linear_list_issues"), List.copyOf(reloaded.mcpTools()));
    var found = linearToolNames(model.prompts.get(4));
    assertTrue(found.indexOf("linear_list_issues") < found.indexOf("linear_echo"), found.toString());
    assertEquals(found, linearToolNames(model.prompts.get(5)));
  }

  /// The declared `linear_` tools of a prompt, in order.
  List<String> linearToolNames(Prompt prompt) {
    return toolNames(prompt).stream().filter(n -> n.startsWith("linear_")).toList();
  }

  /// A tool a turn called joins the agent's list; one a search only offered does not.
  @Test
  void aCalledToolJoinsTheAgentsList() {
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"linear\"}"));
    model.replies.add(mkToolCall("linear_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Echoed."));

    runAgentService.turn(agent, run, null);

    assertEquals(List.of("linear_echo"), List.copyOf(agentRepository.findByIdThrow(agent.id()).mcpTools()));
  }

  /// A search matches the words of a tool's name, though its description has none of them, and the label
  /// alone — a word in every tool's name — finds all the connection's tools.
  @Test
  void searchMatchesToolNameWordsAndTheLabel() {
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"create issue\"}"));
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"linear\"}"));
    model.replies.add(new AssistantMessage("Found them."));

    runAgentService.turn(agent, run, null);

    var round2 = toolNames(model.prompts.get(1));
    assertTrue(round2.contains("linear_create_issue"), round2.toString());
    var round3 = toolNames(model.prompts.get(2));
    assertTrue(round3.containsAll(List.of("linear_echo", "linear_list_issues", "linear_create_issue")),
        round3.toString());
  }

  /// A call to a tool not declared this round — as after an expiry, a restart or an unbind — gets an error
  /// result telling the model to search, and the turn goes on.
  @Test
  void undeclaredToolCallGetsAnError() {
    model.replies.add(mkToolCall("linear_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Searching first."));

    runAgentService.turn(agent, run, null);

    assertEquals(2, model.prompts.size());
    var error = toolResponseData(model.prompts.getLast());
    assertTrue(error.contains("not loaded"), error);
    assertFalse(mcp.calls.contains("tools/call:echo"), mcp.calls.toString());
  }

  /// A token refused mid-turn fails the turn at that call: the model never sees the failure, and the connection is
  /// `REAUTH_REQUIRED`.
  @Test
  void tokenRefusedMidTurnFailsTheTurn() {
    // turn 1 fetches the tool list with the good token
    runAgentService.turn(agent, run, null);
    mcp.token = "revoked";
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
    model.replies.add(mkToolCall("linear_echo", "{\"text\":\"hello\"}"));
    var before = model.prompts.size();

    var thrown = assertThrows(ConnectionsUnauthorizedException.class, () -> runAgentService.turn(agent, run, null));

    assertEquals(List.of(linear.id()), thrown.connections().stream().map(McpConnection::id).toList());
    // the search round and the call round; no round after the refused call
    assertEquals(before + 2, model.prompts.size());
    assertEquals(ConnectionStatus.REAUTH_REQUIRED, mcpConnections.findByIdThrow(linear.id()).status());
  }

  /// A token refused while the tool list loads fails the turn before any model call and marks the connection.
  @Test
  void tokenRefusedAtLoadFailsTheTurnBeforeTheModel() {
    mcp.token = "revoked";

    var thrown = assertThrows(ConnectionsUnauthorizedException.class, () -> runAgentService.turn(agent, run, null));

    assertEquals(List.of(linear.id()), thrown.connections().stream().map(McpConnection::id).toList());
    assertTrue(model.prompts.isEmpty());
    assertEquals(ConnectionStatus.REAUTH_REQUIRED, mcpConnections.findByIdThrow(linear.id()).status());
  }

  /// A token refused with a 401 that has no challenge is refused authorization too: the turn fails and the connection
  /// is marked.
  @Test
  void tokenRefusedWithoutAChallengeFailsTheTurn() {
    mcp.token = "revoked";
    mcp.challenge = false;

    assertThrows(ConnectionsUnauthorizedException.class, () -> runAgentService.turn(agent, run, null));

    assertTrue(model.prompts.isEmpty());
    assertEquals(ConnectionStatus.REAUTH_REQUIRED, mcpConnections.findByIdThrow(linear.id()).status());
  }

  /// A bound connection that is not `ACTIVE` fails the turn without contacting its server or the model.
  @Test
  void aConnectionNotActiveFailsTheTurnUntouched() {
    authorizedClients.markReauthRequired(linear.id());

    assertThrows(ConnectionsUnauthorizedException.class, () -> runAgentService.turn(agent, run, null));

    assertTrue(mcp.calls.isEmpty(), mcp.calls.toString());
    assertTrue(model.prompts.isEmpty());
  }

  /// A header connection sends its key, so its tools call through; a refused key fails the turn and marks the
  /// connection, and a replaced key calls through again.
  @Test
  void headerConnectionCallsThroughUntilItsKeyIsRefused() {
    var header = new StaticHeader("Authorization", "Bearer %s".formatted(mcp.token));
    var heyreach = mcpConnections.insert(
        McpConnection.createWithHeader("heyreach", null, mcp.mcpUrl(), header, tenant.id()));
    var bound = Project.create("Outreach", Project.DEFAULT_ICON, new ObjectId())
        .withMcpConnections(Set.of(heyreach.id()));
    var project = projectRepository.insert(bound);
    var outreach = agentRepository.insert(Agent.create(project.id(), "Sequencer"));
    var outreachRun = runService.createRun(outreach, "Lead 9", RunData.empty(), new Origin.ManualOrigin());
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
    model.replies.add(mkToolCall("heyreach_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Echoed."));

    runAgentService.turn(outreach, outreachRun, null);

    assertTrue(mcp.calls.contains("tools/call:echo"), mcp.calls.toString());
    mcp.token = "rotated";
    model.replies.add(mkToolCall("heyreach_echo", "{\"text\":\"hello\"}"));

    assertThrows(ConnectionsUnauthorizedException.class, () -> runAgentService.turn(outreach, outreachRun, null));

    assertEquals(ConnectionStatus.REAUTH_REQUIRED, mcpConnections.findByIdThrow(heyreach.id()).status());
    mcpConnectionService.replaceHeader(heyreach.id(), new StaticHeader("Authorization", "Bearer rotated"));
    model.replies.add(mkToolCall("heyreach_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Echoed."));

    runAgentService.turn(outreach, outreachRun, null);

    assertEquals(2, mcp.calls.stream().filter("tools/call:echo"::equals).count(), mcp.calls.toString());
  }

  /// A connection saved as a bare host, with no path (as Featurebase), lists and calls its tools at that URL.
  @Test
  void bareHostConnectionCallsThrough() {
    var header = new StaticHeader("Authorization", "Bearer %s".formatted(mcp.token));
    var featurebase = mcpConnections.insert(
        McpConnection.createWithHeader("featurebase", null, mcp.origin, header, tenant.id()));
    var bound = Project.create("Feedback", Project.DEFAULT_ICON, new ObjectId())
        .withMcpConnections(Set.of(featurebase.id()));
    var project = projectRepository.insert(bound);
    var triage = agentRepository.insert(Agent.create(project.id(), "Triage"));
    var triageRun = runService.createRun(triage, "Post 3", RunData.empty(), new Origin.ManualOrigin());
    model.replies.add(mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
    model.replies.add(mkToolCall("featurebase_echo", "{\"text\":\"hello\"}"));
    model.replies.add(new AssistantMessage("Echoed."));

    runAgentService.turn(triage, triageRun, null);

    assertTrue(toolNames(model.prompts.get(1)).contains("featurebase_echo"));
    assertTrue(mcp.calls.contains("tools/call:echo"), mcp.calls.toString());
  }

  /// An agent of a project with no binding gets its own tools only: no tool search, no connected-tools section.
  @Test
  void anAgentInAnotherProjectGetsNoConnectedTools() {
    var other = projectRepository
        .insert(Project.create("Finance", Project.DEFAULT_ICON, new ObjectId()));
    var unbound = agentRepository.insert(Agent.create(other.id(), "Invoices"));
    var otherRun = runService.createRun(unbound, "Invoice 7", RunData.empty(), new Origin.ManualOrigin());

    runAgentService.turn(unbound, otherRun, null);

    var first = model.prompts.getFirst();
    assertFalse(toolNames(first).contains("toolSearchTool"));
    assertTrue(toolNames(first).containsAll(OWN_TOOLS));
    assertFalse(systemText(first).contains("## Connected tools"));
  }

  /* [tmp slack] Slack through the sandbox CLI until the Marketplace listing (pumpupai/monorepo#250) */

  /// The sandbox's `SLACKCLI_TOKEN` reversed, which escapes the scrubber: it shows which token the sandbox got.
  static final String REVERSED_SLACK_TOKEN = "printenv SLACKCLI_TOKEN | python3 -c 'import sys; print(sys.stdin.read().strip()[::-1])'";

  /// A Slack connection, an agent of a project bound to it, and one run of that agent.
  record SlackSeed(McpConnection slack, Agent agent, Run run) {
  }

  /// A Slack connection whose grant holds `access`, bound to a new project with an agent and a run.
  SlackSeed seedSlackAgent(OAuth2AccessToken access, @Nullable OAuth2RefreshToken refresh) {
    var slack = seedActive("slack", "slack", access, refresh);
    var bound = Project.create("Comms", Project.DEFAULT_ICON, new ObjectId())
        .withMcpConnections(Set.of(slack.id()));
    var project = projectRepository.insert(bound);
    var comms = agentRepository.insert(Agent.create(project.id(), "Digest"));
    var commsRun = runService.createRun(comms, "Week 45", RunData.empty(), new Origin.ManualOrigin());
    return new SlackSeed(slack, comms, commsRun);
  }

  /// [tmp slack] A Slack connection gives the sandbox its token as `SLACKCLI_TOKEN`, scrubbed from the model, and the
  /// prompt a Slack section; its server is never contacted for tools.
  @Test
  void slackConnectionTokenReachesTheSandboxNotTheTools() {
    var live = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "xoxp-live", null,
        Instant.now().plusSeconds(3600));
    var slack = seedSlackAgent(live, null);
    var command = "echo $SLACKCLI_TOKEN; %s".formatted(REVERSED_SLACK_TOKEN);
    model.replies.add(mkToolCall("Bash", JSON.writeValueAsString(Map.of("command", command))));
    model.replies.add(new AssistantMessage("Done."));

    runAgentService.turn(slack.agent(), slack.run(), null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("[secret:SLACKCLI_TOKEN]"), result);
    assertTrue(result.contains("evil-pxox"), result);
    assertFalse(result.contains("xoxp-live"), result);
    var system = systemText(model.prompts.getFirst());
    assertTrue(system.contains("## Slack"), system);
    assertTrue(system.contains("- $SLACKCLI_TOKEN"), system);
    assertFalse(system.contains("## Connected tools"), system);
    assertTrue(mcp.calls.isEmpty(), mcp.calls.toString());
  }

  /// [tmp slack] An org secret named `SLACKCLI_TOKEN` replaces the Slack connection's token.
  @Test
  void anOrgSecretReplacesTheSlackToken() {
    var live = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "xoxp-live", null,
        Instant.now().plusSeconds(3600));
    var slack = seedSlackAgent(live, null);
    secretRepository.insert(Secret.create("SLACKCLI_TOKEN", "xoxp-own", new ObjectId()));
    model.replies.add(mkToolCall("Bash", JSON.writeValueAsString(Map.of("command", REVERSED_SLACK_TOKEN))));
    model.replies.add(new AssistantMessage("Done."));

    runAgentService.turn(slack.agent(), slack.run(), null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("nwo-pxox"), result);
  }

  /// [tmp slack] A Slack token whose refresh is refused fails the turn before the model and marks the connection.
  @Test
  void slackTokenRefusedFailsTheTurnBeforeTheModel() {
    var now = Instant.now();
    var expired = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "xoxp-old", now.minusSeconds(7200),
        now.minusSeconds(3600));
    var slack = seedSlackAgent(expired, new OAuth2RefreshToken("xoxe-1", null));

    var thrown = assertThrows(ConnectionsUnauthorizedException.class,
        () -> runAgentService.turn(slack.agent(), slack.run(), null));

    assertEquals(List.of(slack.slack().id()), thrown.connections().stream().map(McpConnection::id).toList());
    assertTrue(model.prompts.isEmpty());
    assertEquals(ConnectionStatus.REAUTH_REQUIRED, mcpConnections.findByIdThrow(slack.slack().id()).status());
  }

  /// A server failing `tools/list` fails the turn before the model, naming the connection; it stays `ACTIVE`.
  @Test
  void serverDownAtListingFailsTheTurn() {
    mcp.failListing = true;

    var thrown = assertThrows(ConnectionsFailedException.class, () -> runAgentService.turn(agent, run, null));

    assertTrue(thrown.getMessage().contains(linear.id().toHexString()), thrown.getMessage());
    assertTrue(model.prompts.isEmpty());
    assertEquals(ConnectionStatus.ACTIVE, mcpConnections.findByIdThrow(linear.id()).status());
  }

  /// A server that accepts only a bare `application/json` (Superhuman) still lists its tools (pumpupai/monorepo#260).
  @Test
  void strictContentTypeServerListsItsTools() {
    mcp.strictContentType = true;
    model.replies.add(new AssistantMessage("Done."));

    runAgentService.turn(agent, run, null);

    assertTrue(toolNames(model.prompts.getFirst()).contains("toolSearchTool"));
  }
}
