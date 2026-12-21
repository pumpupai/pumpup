package pumpup.infra.ai;

import module java.base;

import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.compaction.CompactionRequest;
import org.springframework.ai.session.compaction.CompactionTrigger;
import org.springframework.ai.session.compaction.EventText;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;

/// Compaction once the session's estimated tokens reach `threshold`: the text, as Spring's `TokenCountTrigger`
/// counts it, plus the assistant attachments that a text count misses.
///
/// @param threshold The estimated tokens that start a compaction.
public record AttachmentTokenTrigger(int threshold) implements CompactionTrigger {

  private static final TokenCountEstimator ESTIMATOR = new JTokkitTokenCountEstimator();

  @Override
  public boolean shouldCompact(CompactionRequest request) {
    var tokens = request.events().stream().mapToInt(AttachmentTokenTrigger::calcTokens).sum();
    return tokens >= threshold;
  }

  /// An event's text tokens, plus its message's attachment tokens.
  private static int calcTokens(SessionEvent event) {
    var text = EventText.of(event);
    var attached = event.getMessage().getMetadata().getOrDefault(MongoSessionRepository.ATTACHED_TOKENS, 0);
    return ESTIMATOR.estimate(text) + (int) attached;
  }

  /// The tokens of a text of `chars` characters (or bytes), at about 4 a token: a send's estimate, with no tokenizer.
  public static int estimateTextTokens(long chars) {
    return (int) (chars / 4);
  }
}
