package pumpup.core.ai.requests;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.fasterxml.jackson.annotation.JsonProperty;
import gg.jte.generated.precompiled.Templates;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.ai.content.Media;
import org.springframework.stereotype.Service;

/// Structured-output AI request facade, grouped by use case — older cases are parked in
/// `ignored.core.ai.requests`.
@Slf4j
@RequiredArgsConstructor
@Service
public class StructuredRequestService {

  private final StructuredRequestAIService structuredRequestAIService;
  private final Templates templates;

  /// Structured response schema for a summarisation call.
  @Schema(name = "SummariseResponse")
  public record SummariseResponse(@JsonProperty(required = true) String summary) implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
  }

  /* Summaries *******************/

  /* Transcriptions *******************/

  /// Structured response schema for a transcription call.
  @Schema(name = "TranscribeResponse")
  public record TranscribeResponse(
      @JsonProperty(required = true) String transcription) implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
  }

  /// Transcribe `audio` to text via [StructuredRequestAIService].
  public TranscribeResponse transcribeNotes(Media audio) {
    var userPrompt = templates.promptsMiscTranscribeAudio().render();
    return structuredRequestAIService.sendAIMessage(TranscribeResponse.class, userPrompt, audio);
  }

  /* Extractions *****************/

  /* Agent Messages *******************/

  /* Actions *******************/

}
