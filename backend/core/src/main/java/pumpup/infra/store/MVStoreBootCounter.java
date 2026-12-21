package pumpup.infra.store;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/// Proof-of-life: bumps a persisted boot counter each start — a rising count proves the disk-backed
/// store survives restarts.
@Slf4j
@RequiredArgsConstructor
@Component
public class MVStoreBootCounter {

  private static final String SYSTEM_MAP = "system";

  private final KvStore kv;
  private final Clock clock;

  /// Reads, increments and re-persists the boot count, and records the boot timestamp.
  @EventListener(ApplicationReadyEvent.class)
  public void recordBoot() {
    var count = kv.get(SYSTEM_MAP, "boot-count").map(Long::parseLong).orElse(0L) + 1;
    kv.put(SYSTEM_MAP, "boot-count", Long.toString(count));
    kv.put(SYSTEM_MAP, "last-boot-at", clock.instant().toString());
    log.info("MVStore ready: boot #{}", count);
  }
}
