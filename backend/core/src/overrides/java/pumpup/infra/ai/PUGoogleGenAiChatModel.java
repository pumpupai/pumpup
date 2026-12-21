package pumpup.infra.ai;

import module java.base;

import com.google.genai.Client;
import com.google.genai.types.Candidate;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.core.retry.RetryTemplate;

/// Spring AI's Gemini chat model, also keeping the candidate's `finishMessage` (Gemini's explanation of a
/// finish reason) on the reply under [#FINISH_MESSAGE]. Delete once upstream keeps it (spring-ai#7459).
public final class PUGoogleGenAiChatModel extends GoogleGenAiChatModel {

  public static final String FINISH_MESSAGE = "finishMessage";

  public PUGoogleGenAiChatModel(Client genAiClient, GoogleGenAiChatOptions options,
      ToolCallingManager toolCallingManager,
      RetryTemplate retryTemplate, ObservationRegistry observationRegistry) {
    super(genAiClient, options, toolCallingManager, retryTemplate, observationRegistry);
  }

  /// Upstream's generation, with the candidate's `finishMessage` added to the reply's metadata.
  @Override
  protected List<Generation> responseCandidateToGeneration(Candidate candidate) {
    var generations = super.responseCandidateToGeneration(candidate);
    // one generation per candidate; its message metadata is a mutable copy
    candidate.finishMessage()
        .ifPresent(m -> generations.getFirst().getOutput().getMetadata().put(FINISH_MESSAGE, m));
    return generations;
  }
}
