package pumpup.oss.ai;

import module java.base;

import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.observation.ChatModelObservationConvention;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.retry.RetryTemplate;

import pumpup.infra.ai.GeminiModelProvider;
import pumpup.infra.ai.OpenAiChatModelProvider;
import pumpup.infra.ai.OpenAiResponsesModelProvider;
import pumpup.infra.ai.PUGoogleGenAiChatModel;
import pumpup.infra.config.properties.LlmProps;
import pumpup.infra.config.properties.LlmProps.LlmProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OssAiConfigTest {

  private final OssAiConfig config = new OssAiConfig();
  private final StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
  private final ToolCallingManager toolCallingManager = mock(ToolCallingManager.class);
  private final ObjectProvider<RetryTemplate> retryProvider = emptyFactory.getBeanProvider(RetryTemplate.class);
  private final ObjectProvider<ObservationRegistry> obsProvider = emptyFactory
      .getBeanProvider(ObservationRegistry.class);
  private final ObjectProvider<ChatModelObservationConvention> convProvider = emptyFactory
      .getBeanProvider(ChatModelObservationConvention.class);

  @Test
  void wiresOpenAiResponsesAsDefault() {
    var props = new LlmProps(LlmProvider.OPENAI, "sk-test", "https://api.openai.com/v1", "gpt-6.1-terra",
        "gpt-6.1-terra");

    var model = config.chatModel(props, toolCallingManager, retryProvider, obsProvider, convProvider);
    var provider = config.aiModelProvider(props);

    assertThat(model).isInstanceOf(OpenAiResponsesChatModel.class);
    assertThat(provider).isInstanceOf(OpenAiResponsesModelProvider.class);
  }

  @Test
  void wiresOpenAiChatWithBlankKeyForOllama() {
    var props = new LlmProps(LlmProvider.OPENAI_CHAT, "", "http://localhost:11434", "llama3.1", "llama3.1");

    var model = config.chatModel(props, toolCallingManager, retryProvider, obsProvider, convProvider);
    var provider = config.aiModelProvider(props);

    assertThat(model).isInstanceOf(OpenAiChatModel.class);
    assertThat(provider).isInstanceOf(OpenAiChatModelProvider.class);
  }

  @Test
  void wiresGeminiWithDeveloperApiKeyAndRejectsBlankKey() {
    var valid = new LlmProps(LlmProvider.GEMINI, "test-gemini-key", null, "gemini-2.5-flash", "gemini-2.5-flash-lite");
    var model = config.chatModel(valid, toolCallingManager, retryProvider, obsProvider, convProvider);
    var provider = config.aiModelProvider(valid);

    assertThat(model).isInstanceOf(PUGoogleGenAiChatModel.class);
    assertThat(provider).isInstanceOf(GeminiModelProvider.class);

    var missingKey = new LlmProps(LlmProvider.GEMINI, "  ", null, "gemini-2.5-flash", "gemini-2.5-flash");
    assertThatThrownBy(() -> config.chatModel(missingKey, toolCallingManager, retryProvider, obsProvider, convProvider))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("app.llm.api-key");
  }

  @Test
  void rejectsVertexInOss() {
    var props = new LlmProps(LlmProvider.VERTEX, null, null, "gemini-2.5-flash", "gemini-2.5-flash");

    assertThatThrownBy(() -> config.chatModel(props, toolCallingManager, retryProvider, obsProvider, convProvider))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> config.aiModelProvider(props))
        .isInstanceOf(IllegalStateException.class);
  }
}
