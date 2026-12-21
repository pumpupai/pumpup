package pumpup.infra.ai;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.compaction.CompactionRequest;

import static org.junit.jupiter.api.Assertions.*;

/// The trigger counts a message's attachment tokens beside its text.
class AttachmentTokenTriggerTest {

  /// One short message stays under the threshold; its attachment tokens take it over.
  @Test
  void attachmentTokensCountTowardTheThreshold() {
    var trigger = new AttachmentTokenTrigger(1_000);
    var plain = mkRequest(UserMessage.builder().text("Hi").build());
    var attached = mkRequest(UserMessage.builder().text("Hi")
        .metadata(Map.of(MongoSessionRepository.ATTACHED_TOKENS, 1_120)).build());

    assertFalse(trigger.shouldCompact(plain));
    assertTrue(trigger.shouldCompact(attached));
  }

  /// A request on a session whose one event carries `message`.
  private static CompactionRequest mkRequest(UserMessage message) {
    var session = Session.builder().id("s").build();
    var event = SessionEvent.builder().id("e1").sessionId("s").message(message).build();
    return CompactionRequest.of(session, List.of(event));
  }
}
