package pumpup.infra.cache;

import lombok.extern.slf4j.Slf4j;

import org.ehcache.event.CacheEvent;
import org.ehcache.event.CacheEventListener;
import org.springframework.stereotype.Component;

/// Debug sink for Ehcache lifecycle events — wired as the `<listener>` on every cache template in `ehcache.xml`.
@Slf4j
@Component
public class CacheLogger implements CacheEventListener<Object, Object> {

  /// Logs event type and key only; old/new values stay commented out below to avoid dumping large payloads.
  @Override
  public void onEvent(CacheEvent<?, ?> cacheEvent) {
    //    log.debug("Cache event = {}, Key = {},  Old value = {}, New value = {}",
    //      cacheEvent.getType(), cacheEvent.getKey(), cacheEvent.getOldValue(), cacheEvent.getNewValue());
    log.debug("Cache event = {}, Key = {}", cacheEvent.getType(), cacheEvent.getKey());

  }
}
