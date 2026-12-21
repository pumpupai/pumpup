package pumpup;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import io.flamingock.api.annotations.EnableFlamingock;
import io.flamingock.api.annotations.Stage;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.ApplicationPidFileWriter;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;

/// Spring Boot entrypoint: boot listeners, the Flamingock migration stage, and the startup command-line runners
/// (version log, local dev seed).
@Slf4j
@ConfigurationPropertiesScan(basePackages = { "pumpup.infra.config", "pumpup.common.config" })
@EnableFlamingock(stages = @Stage(location = "pumpup.infra.migration"))
@SpringBootApplication
public class Backend {
  static {
    // ehcache.xml substitutes `${pu.cache.dir}` from a sysprop while parsing the XML, before the Spring
    // `Environment` exists — so no `app.*` record can supply it. Cloud envs override it via -D.
    if (System.getProperty("pu.cache.dir") == null) {
      System.setProperty("pu.cache.dir", System.getProperty("user.dir") + "/.local/cache");
    }
  }

  /// Boots Spring with a PID-file listener and a default uncaught-exception logger.
  static void main(String[] args) {
    Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
      log.error("Uncaught exception in thread {}", thread.getName(), throwable);
    });

    // PID file writer reads path from `spring.pid.file` (repo root; Cloud envs redirect it to a volume).
    new SpringApplicationBuilder()
        .sources(Backend.class)
        .listeners(new ApplicationPidFileWriter())
        .run(args);
  }

  /// Boots without a web server, for exploring beans from a jshell REPL.
  public static ApplicationContext jshell() {
    return new SpringApplicationBuilder(Backend.class).web(WebApplicationType.NONE).run();
  }

  /// Logs API version + build number at startup — from `META-INF/build-info.properties`, written by the
  /// spring-boot-maven-plugin `build-info` goal.
  @Bean
  @Order(0)
  public CommandLineRunner versionLogger(BuildProperties buildProperties, GitProperties gitProperties) {
    return args -> log.info("Backend v{} (build {}, hash {}) starting",
        buildProperties.getVersion(),
        buildProperties.get("build.number"),
        Objects.requireNonNullElse(gitProperties.getShortCommitId(), "dev"));
  }

  /// Startup runner — local dev only.
  @Bean
  @Order(1)
  @Profile("local")
  public CommandLineRunner commandLineRunner() {
    return args -> {
      //  TODO - can add initial users to the app here if needed when persisting them
      log.info("Running command line runner");
    };
  }
}
