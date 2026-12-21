package pumpup.io.webhook;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/// Cursor math — the same-second floor + rewind the watermark rides. Pure, no Spring.
class WebhookRelayCursorTest {

  /// The bound is the watermark's second minus the rewind, floored to that second's minimum id.
  @Test
  void lowerBoundRewindsThenFloorsToSecond() {
    var watermark = new ObjectId(Date.from(Instant.ofEpochSecond(1_700_000_050L)));
    var bound = WebhookRelay.lowerBound(watermark, Duration.ofSeconds(5));
    assertEquals(1_700_000_045, bound.getTimestamp());
    var bytes = bound.toByteArray();
    for (var i = 4; i < 12; i++) {
      assertEquals(0, bytes[i], "byte %d must be zero".formatted(i));
    }
  }

  /// A watermark near the Unix epoch never rewinds past it.
  @Test
  void lowerBoundClampsAtEpoch() {
    var watermark = new ObjectId(Date.from(Instant.ofEpochSecond(3L)));
    var bound = WebhookRelay.lowerBound(watermark, Duration.ofSeconds(5));
    assertEquals(0, bound.getTimestamp());
  }
}
