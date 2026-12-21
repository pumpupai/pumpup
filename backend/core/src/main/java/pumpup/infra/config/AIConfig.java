package pumpup.infra.config;

import module java.base;

import lombok.RequiredArgsConstructor;

import gg.jte.generated.precompiled.Templates;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springaicommunity.agent.tools.BraveWebSearchTool;
import org.springaicommunity.agent.tools.SmartWebFetchTool;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.bson.types.ObjectId;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.content.Media;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.SessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.ChatModelSummarizer;
import org.springframework.ai.session.compaction.CompactionStrategy;
import org.springframework.ai.session.compaction.CompactionTrigger;
import org.springframework.ai.session.compaction.EventText;
import org.springframework.ai.session.compaction.TokenCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.session.tool.SessionRecallTools;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.template.NoOpTemplateRenderer;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.ai.tool.resolution.ToolCallbackResolver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.client.ClientAuthorizationException;

import pumpup.infra.ai.Turns;
import pumpup.infra.ai.Turns.AgentTurn;
import pumpup.infra.ai.Turns.ChatTurn;
import pumpup.infra.ai.AiModelProvider;
import pumpup.infra.ai.AttachmentTokenTrigger;
import pumpup.infra.ai.FailedFinishAdvisor;
import pumpup.core.assistant.UserNoteAdvisor;
import pumpup.core.agent.advisors.McpToolSearchAdvisor;
import pumpup.infra.ai.RoundLogAdvisor;
import pumpup.core.agent.advisors.ToolLimitAdvisor;
import pumpup.core.integration.McpConnectionToolsService;
import pumpup.core.integration.McpExceptions.ConnectionsUnauthorizedException;
import pumpup.infra.auth.oauth2client.McpConnectionAuthorizedClientService;
import pumpup.infra.config.properties.AgentProps;
import pumpup.infra.config.properties.AssistantProps;

/// Provider-agnostic Spring AI wiring: chat clients, session advisors, tool resolution, and the sandbox Docker client.
/// `@Lazy`: this construction is AI-only work, deferred off the boot path to first use.
@RequiredArgsConstructor
@Configuration(proxyBeanMethods = false)
@Lazy
public class AIConfig {

  /// Structured-output requests (`StructuredRequestAIService`): JSON responses, schema set per call.
  @Bean("structuredClient")
  public ChatClient structuredClient(ChatClient.Builder chatClientBuilder, AiModelProvider aiModelProvider) {
    return chatClientBuilder
        .defaultOptions(aiModelProvider.lightOptions())
        .defaultTemplateRenderer(new NoOpTemplateRenderer())
        .build();
  }

  /// The Playbook summaries (`SummaryService`): default model, with plain text out.
  @Bean("summaryClient")
  public ChatClient summaryClient(ChatClient.Builder chatClientBuilder, AiModelProvider aiModelProvider) {
    return chatClientBuilder
        .defaultOptions(aiModelProvider.lightOptions())
        .defaultTemplateRenderer(new NoOpTemplateRenderer())
        .build();
  }

  /// Tool failures return to the model as their message; a duplicate name says so. An MCP tool's authorization
  /// failure marks its MCP connection `REAUTH_REQUIRED`; in an agent turn it throws [ConnectionsUnauthorizedException].
  @Bean
  public ToolExecutionExceptionProcessor toolExecutionExceptionProcessor(
      McpConnectionAuthorizedClientService authorizedClients) {
    return e -> {
      var authFailure = McpConnectionToolsService.findAuthorizationFailure(e).orElse(null);
      return switch (authFailure) {
        case ClientAuthorizationException f -> {
          // the OAuth registration id is the MCP connection id
          var connection = authorizedClients.markReauthRequired(new ObjectId(f.getClientRegistrationId()));
          yield switch (Turns.TURN.get()) {
            // ends the turn before the model can act on the failure, and the run loop stops the run
            case AgentTurn _ -> throw new ConnectionsUnauthorizedException(List.of(connection));
            // the chat tells its owner
            case ChatTurn t -> "%s needs reconnecting by an admin at Connections (/projects/%s/connections)"
                .formatted(connection.label(), t.projectId());
          };
        }
        case null -> switch (e.getCause()) {
          // a unique-index clash: a project or agent name the assistant's tools write
          case DuplicateKeyException _ -> "Name already in use";
          case null, default -> Objects.toString(e.getMessage(), "tool execution failed");
        };
      };
    };
  }

  /// A call to a tool not declared this round — an MCP tool found before an expiry, restart or unbind, or a made-up
  /// name — answers with an error instead of failing the turn. Consulted via `spring.ai.tools.resolution.fallback`.
  @Bean
  public ToolCallbackResolver toolCallbackResolver() {
    return name -> new ToolCallback() {
      @Override
      public ToolDefinition getToolDefinition() {
        return ToolDefinition.builder().name(name).description("").inputSchema("{}").build();
      }

      @Override
      public String call(String toolInput) {
        return ("tool %s is not loaded — call toolSearchTool to find it, or report it if its MCP connection "
            + "is unavailable").formatted(name);
      }
    };
  }

  /// Defers the MCP tools behind `toolSearchTool`; added per model call when the agent has any.
  @Bean
  public McpToolSearchAdvisor mcpToolSearchAdvisor(ToolCallingManager toolCallingManager,
      SessionService sessionService) {
    return new McpToolSearchAdvisor(toolCallingManager, sessionService);
  }

  /// Transcript store for agent runs (session id = run id) and project chats (session id = project id), durable in
  /// Mongo via `MongoSessionRepository`.
  @Bean
  @Primary
  public SessionService agentSessionService(SessionRepository repository) {
    return DefaultSessionService.builder().sessionRepository(repository).build();
  }

  /// The hosted agent's client: provider options, session advisors, session recall, and the tool-limit guard +
  /// round logging inside the tool loop. Compaction = an LLM summary of the older turns, past a token threshold.
  @Bean("runAgentClient")
  public ChatClient runAgentClient(ChatClient.Builder chatClientBuilder, ChatModel chatModel,
      AiModelProvider aiModelProvider, AgentProps props, SessionService sessions) {
    // Spring AI's own summary prompt; a run's continuation messages already name the files they attach
    var summariser = mkSummariser(chatModel, aiModelProvider).build();
    var compaction = WindowCompactionStrategy.builder()
        .tokenBudget(props.keepTokens())
        .summarizer(summariser)
        .build();
    var trigger = TokenCountTrigger.builder().threshold(props.compactAtTokens()).build();
    var sessionAdvisors = mkSessionAdvisors(sessions, trigger, compaction);
    return chatClientBuilder
        .defaultOptions(aiModelProvider.turnOptions(props.model(), props.thinkingLevel(), props.maxOutputTokens(),
            true))
        // the turn advisor (+200) wraps the tool loop; memory / tool-limit guard / round logging: orders +1000 / +350
        // / +1300 sit past ToolCallingAdvisor's +300, so all see every round
        .defaultAdvisors(sessionAdvisors)
        .defaultAdvisors(new ToolLimitAdvisor(), new RoundLogAdvisor(), new FailedFinishAdvisor())
        .defaultTools(SessionRecallTools.builder(sessions).build())
        .defaultTemplateRenderer(new NoOpTemplateRenderer())
        .build();
  }

  /// The assistant's client: the hosted agent's advisors bar the tool-limit guard, on the chat model and the same
  /// session store. Compaction = an LLM summary of the older events, past a token threshold that counts attachments.
  @Bean("assistantClient")
  public ChatClient assistantClient(ChatClient.Builder chatClientBuilder, ChatModel chatModel,
      AiModelProvider aiModelProvider, AssistantProps props, SessionService sessions, Templates templates) {
    return mkChatClient(chatClientBuilder, chatModel, aiModelProvider, props, sessions, templates);
  }

  /// A chat client on the chat model with the hosted agent's advisors, on `sessions`.
  private ChatClient mkChatClient(ChatClient.Builder chatClientBuilder, ChatModel chatModel,
      AiModelProvider aiModelProvider, AssistantProps props, SessionService sessions, Templates templates) {
    var summaryPrompt = templates.promptsChatSummary().render();
    var summariser = mkSummariser(chatModel, aiModelProvider)
        .systemPrompt(summaryPrompt)
        // the summariser sees text only: name the files a message carried
        .eventFormatter(e -> switch (e.getMessage()) {
          case UserMessage u when !u.getMedia().isEmpty() -> {
            var names = u.getMedia().stream().map(Media::getName).collect(Collectors.joining(", "));
            yield "%s [attached: %s]".formatted(EventText.of(e), names);
          }
          default -> EventText.of(e);
        })
        .build();
    var compaction = WindowCompactionStrategy.builder()
        .lastEvents(props.keepEvents())
        .summarizer(summariser)
        .build();
    var sessionAdvisors = mkSessionAdvisors(sessions, new AttachmentTokenTrigger(props.compactAtTokens()), compaction);
    return chatClientBuilder
        .defaultOptions(aiModelProvider.turnOptions(props.model(), props.thinkingLevel(), props.maxOutputTokens(),
            false))
        .defaultAdvisors(sessionAdvisors)
        .defaultAdvisors(new RoundLogAdvisor(), new UserNoteAdvisor(), new FailedFinishAdvisor())
        .defaultTemplateRenderer(new NoOpTemplateRenderer())
        .build();
  }

  /// The compaction summariser on the default model, called straight on the model: no advisors, no session.
  private static ChatModelSummarizer.Builder mkSummariser(ChatModel chatModel, AiModelProvider aiModelProvider) {
    var options = aiModelProvider.lightOptions().build();
    return ChatModelSummarizer.builder(chatModel).chatOptions(options);
  }

  /// The turn and memory advisors on `sessions`, compacting by `trigger` and `strategy`.
  private static List<Advisor> mkSessionAdvisors(SessionService sessions, CompactionTrigger trigger,
      CompactionStrategy strategy) {
    // the session id in the tool context is how session recall finds its session
    return SessionAdvisors.builder(sessions)
        .sessionIdInToolContext(true)
        .compaction(trigger, strategy)
        .build();
  }

  /// `WebFetch`, summarised by its own lightweight client; domain safety check controlled
  /// by `app.agent.web-fetch-safety-check`.
  @Bean
  public SmartWebFetchTool webFetchTool(@Lazy ChatClient.Builder chatClientBuilder, AiModelProvider aiModelProvider,
      AgentProps props) {
    // the tool has no proxyable ctor, so the lazy hop sits on the builder it holds
    // on the default ST renderer: the tool's prompt is a `{content}` template, which NoOp would send verbatim
    var summariser = chatClientBuilder
        .defaultOptions(aiModelProvider.lightOptions())
        .build();
    return SmartWebFetchTool.builder(summariser).domainSafetyCheck(props.webFetchSafetyCheck()).build();
  }

  /// `WebSearch`: Brave Search, 10 results, allowed/blocked domains filtered client-side. Absent when unconfigured.
  @Bean
  @ConditionalOnExpression("!'${app.agent.brave-api-key:}'.isBlank()")
  public BraveWebSearchTool webSearchTool(AgentProps props) {
    return BraveWebSearchTool.builder(Objects.requireNonNull(props.braveApiKey())).build();
  }

  /// The `Bash` tool's daemon connection, shared by every run's [pumpup.core.agent.sandbox.DockerRunExecBackend].
  /// `DOCKER_HOST` when set, else `unix:///var/run/docker.sock` — the socket the VM mounts into this container.
  @Bean
  @ConditionalOnProperty(name = "app.agent.sandbox.backend", havingValue = "docker", matchIfMissing = true)
  public DockerClient dockerClient() {
    var config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
    // no response timeout: an attached container runs for as long as the tool's own timeout allows
    var http = new ApacheDockerHttpClient.Builder()
        .dockerHost(config.getDockerHost())
        .sslConfig(config.getSSLConfig())
        .build();
    return DockerClientImpl.getInstance(config, http);
  }

  /// The sandbox cap: `Bash` calls across every turn queue here for a container slot (`sandbox.max-concurrent`).
  /// The free-permit gauge is the sandbox-pressure signal for Stackdriver.
  @Bean
  public Semaphore sandboxPermits(AgentProps props, MeterRegistry meters) {
    var permits = new Semaphore(props.sandbox().maxConcurrent());
    Gauge.builder("pumpup.sandbox.permits", permits, Semaphore::availablePermits).register(meters);
    return permits;
  }

}
