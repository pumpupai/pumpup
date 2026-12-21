package pumpup.io.webhook;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.bson.types.ObjectId;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import pumpup.domain.run.EventRepository;
import pumpup.infra.config.properties.WebhookRelayProps;
import pumpup.infra.store.KvStore;

/// Single-node webhook outbox relay: each poll (`Tasks.pollWebhookRelay`, fixed delay) reads the `event`
/// collection past a disk-persisted watermark and hands each event to Svix (mocked). One global cross-tenant
/// cursor riding the `_id` PK; Svix owns retry/backoff/fan-out/dedup.
@Slf4j
@RequiredArgsConstructor
@Component
public class WebhookRelay {

  private static final String MAP = "webhook-relay";
  private static final String KEY = "watermark";

  private final WebhookRelayProps props;
  private final EventRepository events;
  private final KvStore kv;
  private final Clock clock;
  private final WebhookSender sender;

  /// Ids delivered within the live rewind window — skips re-shipping the overlap each poll re-scans.
  /// In-memory only (the watermark is the durable cursor); pruned below the floor, cleared on re-init.
  private final NavigableSet<ObjectId> delivered = new TreeSet<>();

  /// One poll. First run (no watermark) seeds it to now and delivers nothing — start-from-now,
  /// skipping pre-existing history. Returns the number of events delivered.
  public int pollOnce() {
    return kv.get(MAP, KEY)
        .map(hex -> deliverFrom(new ObjectId(hex)))
        .orElseGet(this::initWatermark);
  }

  /// Seed the watermark at the current second so only events from now on are delivered.
  private int initWatermark() {
    delivered.clear(); // start-from-now: no prior delivery memory to keep
    var now = minObjectIdForSecond((int) clock.instant().getEpochSecond());
    kv.put(MAP, KEY, now.toHexString());
    log.info("Webhook relay watermark initialised at {}", now);
    return 0;
  }

  /// Drain events past the rewound floor in `_id`-ordered pages, advancing after each so a multi-batch
  /// backlog clears this poll. The rewind overlap is re-scanned but skipped via `delivered`; only unseen ids ship.
  private int deliverFrom(ObjectId watermark) {
    var limit = Limit.of(props.batchSize());
    // first-page floor is synthetic (zeroed lower bytes) — never equals a real id, so strict `>` loses nothing
    var floor = lowerBound(watermark, props.rewind());
    delivered.headSet(floor, false).clear(); // forget ids the rewind can no longer reach back to
    var batch = events.findByIdGreaterThanOrderByIdAsc(floor, limit);
    var sent = 0;
    var advanced = watermark;
    while (!batch.isEmpty()) {
      // A send throw aborts this poll; the watermark holds, so the page retries next tick. Per-event
      // isolation / DLQ waits for the real Svix client (the logging mock never throws).
      for (var event : batch) {
        // skip the already-delivered overlap; a late-committer (id below the watermark, never seen) isn't
        // in the set so it still ships once. Send before remembering, else a throw would mark it delivered.
        if (!delivered.contains(event.id())) {
          sender.send(event);
          delivered.add(event.id());
          sent++;
        }
      }
      advanced = batch.getLast().id();
      kv.put(MAP, KEY, advanced.toHexString());
      batch = switch (batch.size() < props.batchSize()) {
        case true -> List.of(); // partial page → caught up
        case false -> events.findByIdGreaterThanOrderByIdAsc(advanced, limit); // full page → keep draining
      };
    }
    if (sent > 0) {
      log.info("Webhook relay delivered {} events, watermark={}", sent, advanced);
    }
    return sent;
  }

  /// Minimum ObjectId for an epoch-second: 4-byte big-endian timestamp set, lower 8 bytes zeroed.
  static ObjectId minObjectIdForSecond(int epochSecond) {
    var bytes = ByteBuffer.allocate(12).putInt(epochSecond).array();
    return new ObjectId(bytes);
  }

  /// Poll lower bound: rewind the watermark's second by `rewind` (clamped at the epoch), then floor.
  /// Rewinding *and* flooring; doing only one reopens the same-second gap under concurrent writes.
  static ObjectId lowerBound(ObjectId watermark, Duration rewind) {
    var second = Math.max(0, watermark.getTimestamp() - (int) rewind.toSeconds());
    return minObjectIdForSecond(second);
  }
}
