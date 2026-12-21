package pumpup.core.ai.requests;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import gg.jte.generated.precompiled.Templates;

import pumpup.infra.ai.AiModelProvider;

/// Structured-output `ChatClient` wrapper — not called directly; go through [StructuredRequestService].
@Slf4j
@RequiredArgsConstructor
@Service
public class StructuredRequestAIService {
  /// Deferred: the Vertex/GenAI credential chain must not run on the boot path.
  @Lazy
  @Qualifier("structuredClient")
  private final ChatClient chatClient;
  private final AiModelProvider aiModelProvider;
  private final Templates templates;
  /// Caps concurrent structured AI calls against the model backend.
  private static final Semaphore semaphore = new Semaphore(20);

  //  StructuredRequestAIService(VertexAiGeminiChatModel chatModel, PromptBuilderService promptBuilderService) { //, ChatClient.Builder chatClientBuilder) {
  //    // setup any defaults for the chat client here...
  //    chatClient = ChatClient.builder(chatModel)
  //      //.defaultAdvisors(new SimpleLoggerAdvisor())
  //      .build();
  //
  //    this.promptBuilderService = promptBuilderService;
  //  }

  /// Per-request JSON-schema response format for models that support it; unused so far.
  /// Spring AI 2.0: `.options()` takes a builder, not a built instance — merged at the `ChatClient` level.
  <T> ChatOptions.Builder<?> getCustomOptions(Class<T> clazz) {
    var jsonSchema = new BeanOutputConverter<>(clazz).getJsonSchema();
    return aiModelProvider.structuredOptions(jsonSchema);
  }

  /// Run one structured-output chat call for `userPrompt`, gated by [#semaphore].
  public <Resp> Resp sendAIMessage(Class<Resp> clazz, String userPrompt, Media... media) {
    try {
      log.info("{} available permits", semaphore.availablePermits());
      semaphore.acquire();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new TaskRejectedException("Thread interrupted while waiting for semaphore", e);
    }

    try {
      Resp res = chatClient.prompt()
          .options(getCustomOptions(clazz))
          .system(templates.promptsSystemAgent().render())
          .user(u -> u.text(userPrompt).media(media))
          // .functions
          .advisors(List.of())
          .call()
          .entity(clazz);

      log.debug("{}", res);
      return Objects.requireNonNull(res);
    } finally {
      semaphore.release();
    }
  }
}
