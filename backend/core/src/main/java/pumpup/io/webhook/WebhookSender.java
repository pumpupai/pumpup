package pumpup.io.webhook;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import pumpup.domain.run.Event;

/// Hands one HITL event to the tenant's Svix app; `event.id()` is the Svix dedup/idempotency key.
/// Swapping the logging mock for a real Svix client is a second nested impl — the relay never changes.
public interface WebhookSender {

  /// Deliver `event` to the tenant's Svix app.
  void send(Event event);

  /// Mock sender — logs the would-be POST at DEBUG instead of sending. Svix owns real retry/fan-out/dedup.
  @Slf4j
  @Component
  class Logging implements WebhookSender {
    /// Logs the payload; ships nothing.
    @Override
    public void send(Event event) {
      log.debug("[svix-mock] POST msgId={} type={} run={}",
          event.id(), event.eventType(), event.runId());
    }
  }
}
