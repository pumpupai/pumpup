package pumpup.io.webhook;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event;
import pumpup.domain.run.EventRepository;
import pumpup.infra.config.properties.WebhookRelayProps;
import pumpup.infra.store.KvStore;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

/// Drives `WebhookRelay.pollOnce()` directly (the background thread is off in the test profile):
/// start-from-now init, history-skipping, cursor delivery, and the rewind overlap.
class WebhookRelayIntegrationTest extends BaseIntegrationTest {

  /// A [WebhookSender] that records every call instead of delivering, so tests can assert on delivery.
  static final class CapturingSender implements WebhookSender {
    final List<ObjectId> sent = new CopyOnWriteArrayList<>();

    @Override
    public void send(Event event) {
      sent.add(event.id());
    }
  }

  @Autowired
  WebhookRelayProps props;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  KvStore kv;
  @Autowired
  Clock clock; // fixed in the test profile — stamp seed ids off it, not wall-clock

  private final CapturingSender sender = new CapturingSender();
  private WebhookRelay relay;

  /// Clears events and the watermark, builds a relay on the capturing sender.
  @BeforeEach
  void setUp() {
    eventRepository.deleteAll();
    kv.delete("webhook-relay", "watermark");
    relay = new WebhookRelay(props, eventRepository, kv, clock, sender);
    mkTenant("org_a", "Org A");
  }

  /// Inserts an event with its `_id` stamped at `at` (second resolution; the driver's
  /// counter keeps repeated same-second ids distinct).
  private ObjectId seedEvent(Instant at) {
    // the pre-set _id makes isNew() false, so auditing skips @CreatedDate — stamp timestamp by hand
    var event = Event.of(new ObjectId(), new ObjectId(), new ObjectId(),
        Types.Actor.AGENT, Types.Actor.AGENT, new Event.Payload.Note("n", false))
        .withId(new ObjectId(Date.from(at)))
        .withTimestamp(at);
    return eventRepository.insert(event).id();
  }

  /// A first poll seeds the watermark at now and delivers nothing — pre-existing history isn't replayed; then
  /// new events deliver on the next poll.
  @Test
  void deliversNewEventsAndSkipsHistory() {
    seedEvent(clock.instant().minusSeconds(3600));
    assertEquals(0, relay.pollOnce(), "the first poll only seeds the watermark");
    assertTrue(sender.sent.isEmpty());
    var newA = seedEvent(clock.instant());
    var newB = seedEvent(clock.instant());

    var delivered = relay.pollOnce();

    assertEquals(2, delivered);
    assertEquals(Set.of(newA, newB), Set.copyOf(sender.sent));
  }

  /// An event whose `_id` is below the current watermark but becomes visible late still ships exactly
  /// once, via the rewind — the already-sent event ahead of it does not re-ship.
  @Test
  void lateCommittingEventBelowWatermarkStillShipsOnce() {
    relay.pollOnce(); // init at now
    var ahead = seedEvent(clock.instant());
    relay.pollOnce(); // deliver `ahead`, watermark = ahead
    sender.sent.clear();
    // a straggler with an earlier _id becomes visible after the watermark passed it — the rewind's job
    var straggler = seedEvent(clock.instant().minusSeconds(2));

    var first = relay.pollOnce(); // rewind catches the straggler, skips the already-sent `ahead`

    assertEquals(1, first);
    assertEquals(straggler, sender.sent.getFirst());
    assertNotEquals(ahead, sender.sent.getFirst());
    sender.sent.clear();

    var second = relay.pollOnce(); // nothing new; neither re-ships

    assertEquals(0, second);
    assertTrue(sender.sent.isEmpty());
  }
}
