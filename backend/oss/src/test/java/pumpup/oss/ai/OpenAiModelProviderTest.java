package pumpup.oss.ai;

import module java.base;

import com.openai.errors.OpenAIServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.tool.ToolCallback;

import pumpup.infra.ai.OpenAiChatModelProvider;
import pumpup.infra.ai.OpenAiResponsesModelProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenAiModelProviderTest {

  private final OpenAiResponsesModelProvider responsesProvider = new OpenAiResponsesModelProvider("gpt-6.1-terra");
  private final OpenAiChatModelProvider chatProvider = new OpenAiChatModelProvider("gpt-4o-mini");

  @Test
  void responsesTurnAndLightOptionsBindModelsReasoningAndMaxTokens() {
    var turn = (OpenAiResponsesChatOptions) responsesProvider.turnOptions("gpt-6.1-terra", "MEDIUM", 8192, true)
        .build();
    var quietTurn = (OpenAiResponsesChatOptions) responsesProvider.turnOptions("gpt-6.1-terra", "LOW", 4096, false)
        .build();
    var light = (OpenAiResponsesChatOptions) responsesProvider.lightOptions().build();

    assertThat(turn.getModel()).isEqualTo("gpt-6.1-terra");
    assertThat(turn.getMaxTokens()).isEqualTo(8192);
    assertThat(turn.getReasoningEffort()).isEqualTo("medium");
    assertThat(turn.getReasoningSummary()).isEqualTo("auto");
    assertThat(quietTurn.getReasoningEffort()).isEqualTo("low");
    assertThat(quietTurn.getReasoningSummary()).isNull();
    assertThat(light.getModel()).isEqualTo("gpt-6.1-terra");
  }

  @Test
  void responsesStructuredOptionsSetsStrictJsonSchema() {
    var schemaJson = """
        {"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"],"additionalProperties":false}
        """;
    var options = (OpenAiResponsesChatOptions) responsesProvider.structuredOptions(schemaJson).build();
    var format = options.getResponseFormat();

    assertThat(format).isNotNull();
    assertThat(format.getType()).isEqualTo(ResponseFormat.Type.JSON_SCHEMA);
    assertThat(format.getStrict()).isTrue();
    assertThat(format.getJsonSchema()).isEqualTo(schemaJson);
  }

  @Test
  void chatTurnAndLightOptionsBindModelsAndMaxTokens() {
    var turn = (OpenAiChatOptions) chatProvider.turnOptions("gpt-4o", "LOW", 8192, true).build();
    var light = (OpenAiChatOptions) chatProvider.lightOptions().build();

    assertThat(turn.getModel()).isEqualTo("gpt-4o");
    assertThat(turn.getMaxTokens()).isEqualTo(8192);
    assertThat(light.getModel()).isEqualTo("gpt-4o-mini");
  }

  @Test
  void chatStructuredOptionsSetsStrictJsonSchema() {
    var schemaJson = """
        {"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"],"additionalProperties":false}
        """;
    var options = (OpenAiChatOptions) chatProvider.structuredOptions(schemaJson).build();
    var format = options.getResponseFormat();

    assertThat(format).isNotNull();
    assertThat(format.getType()).isEqualTo(ResponseFormat.Type.JSON_SCHEMA);
    assertThat(format.getStrict()).isTrue();
    assertThat(format.getJsonSchema()).isEqualTo(schemaJson);
  }

  @Test
  void wrapToolsReturnsCallbacksUnchanged() {
    var cb = mock(ToolCallback.class);
    assertThat(responsesProvider.wrapTools(cb)).containsExactly(cb);
    assertThat(chatProvider.wrapTools(cb)).containsExactly(cb);
  }

  @Test
  void isProviderClientErrorMatchesNonRateLimit4xxOnly() {
    var badRequest = mock(OpenAIServiceException.class);
    when(badRequest.statusCode()).thenReturn(400);
    var rateLimit = mock(OpenAIServiceException.class);
    when(rateLimit.statusCode()).thenReturn(429);
    var serverError = mock(OpenAIServiceException.class);
    when(serverError.statusCode()).thenReturn(500);

    for (var provider : List.of(responsesProvider, chatProvider)) {
      assertThat(provider.isProviderClientError(badRequest)).isTrue();
      assertThat(provider.isProviderClientError(rateLimit)).isFalse();
      assertThat(provider.isProviderClientError(serverError)).isFalse();
      assertThat(provider.isProviderClientError(new RuntimeException("boom"))).isFalse();
    }
  }
}
