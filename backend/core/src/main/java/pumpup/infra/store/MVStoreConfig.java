package pumpup.infra.store;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.h2.mvstore.MVStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import pumpup.infra.config.properties.PUConfigProps;
import pumpup.infra.config.components.EnvService;

/// Opens the embedded H2 MVStore under `app.core.data-path`; Spring closes (flushes) it on shutdown.
/// Test mode → in-memory (each cached test context gets its own lock-free store; no `.data/pumpup.mv` contention).
@Slf4j
@RequiredArgsConstructor
@Configuration
public class MVStoreConfig {

  /// Store file under the data-path — the pu-data volume in Cloud.
  public static final String STORE_FILE = "pumpup.mv";

  private final PUConfigProps config;
  private final EnvService envService;

  /// File-backed MVStore from the data-path; in test mode an in-memory store to avoid cross-context file locks.
  @Bean(destroyMethod = "close")
  public MVStore mvStore() throws IOException {
    return switch (envService.inTestMode()) {
      case true -> {
        log.info("MVStore in-memory (test mode)");
        yield new MVStore.Builder().open();
      }
      case false -> {
        var dir = Path.of(config.dataPath());
        Files.createDirectories(dir);
        var file = dir.resolve(STORE_FILE);
        log.info("MVStore opened at {}", file);
        yield new MVStore.Builder().fileName(file.toString()).open();
      }
    };
  }
}
