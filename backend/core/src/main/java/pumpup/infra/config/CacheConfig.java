package pumpup.infra.config;

import lombok.extern.slf4j.Slf4j;

import org.springframework.boot.cache.autoconfigure.JCacheManagerCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/// Basic caching setup, moved into separate file from AppConfig due to circular dep
@Slf4j
@EnableCaching
@Configuration
public class CacheConfig {

  /// No-op customization — touches the cache manager's properties, closed state, cache names and URI,
  /// discarding every result.
  @Bean
  public JCacheManagerCustomizer jCacheManagerCustomizer() {
    return cacheManager -> {
      var _ = cacheManager.getProperties();
      var _ = cacheManager.isClosed();
      var _ = cacheManager.getCacheNames();
      var _ = cacheManager.getURI();
    };
  }
}
