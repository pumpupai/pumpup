package pumpup.infra.config;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;

import gg.jte.generated.precompiled.StaticTemplates;
import gg.jte.generated.precompiled.Templates;
import gg.jte.generated.web.StaticWebTemplates;
import gg.jte.generated.web.WebTemplates;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.task.SimpleAsyncTaskSchedulerCustomizer;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.TaskDecorator;
import org.springframework.data.projection.ProjectionFactory;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;

import pumpup.common.Utils;
import pumpup.external.AnalyticsService;

/// General app-scoped beans with no more specific config class: async/scheduling executors, JTE templating,
/// FE/API contract version records, and other framework wiring.
@Slf4j
@EnableAspectJAutoProxy
@EnableAsync
@EnableScheduling
@RequiredArgsConstructor
@Configuration
public class AppConfig {

  /// Lazy — the async configurer bean is created early; the handlers only fire post-boot.
  private final ObjectProvider<AnalyticsService> analytics;

  /// App-wide clock — inject instead of calling `Instant.now()` so tests can fix the time (`backend/CLAUDE.md`).
  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }

  /// FE bundle identity. `"dev"` when Vite dev-server is serving the FE (no manifest on BE classpath).
  @NullMarked
  public record FeBuildVersion(String hash) {
    public static final String DEV = "dev";
  }

  /// Reads `static/build-version.txt` written by the Vite build. `"dev"` when absent.
  @Bean
  public FeBuildVersion feBuildVersion() throws IOException {
    var resource = new ClassPathResource("static/build-version.txt");
    if (!resource.exists()) {
      log.info("FE build-version.txt absent — FeBuildVersion = 'dev'");
      return new FeBuildVersion(FeBuildVersion.DEV);
    }
    try (var in = resource.getInputStream()) {
      var hash = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
      log.info("FE build hash: {}", hash);
      return new FeBuildVersion(hash);
    }
  }

  /// Public-API contract version = the product's semver major (bump-my-version → pom `<revision>`).
  @NullMarked
  public record ApiVersion(int major) {
    /// Request header carrying the client's contract version on `/api/**`.
    public static final String HEADER = "X-API-Version";
    /// Response header advertising the server's current version on a 426 rejection.
    public static final String SERVER_HEADER = "X-Server-API-Version";

    /// Wire token for the version headers.
    public String value() {
      return String.valueOf(major);
    }
  }

  /// Derives [ApiVersion] from `build-info.properties` (`build-info` goal; same dev-workflow
  /// caveat as `git.properties`) — defaults to major 0 when absent.
  @Bean
  public ApiVersion apiVersion(ObjectProvider<BuildProperties> buildProperties) {
    var props = buildProperties.getIfAvailable();
    var version = Utils.mapIfNonNull(props, BuildProperties::getVersion);
    return switch (version) {
      case String v -> {
        var major = v.split("\\.")[0];
        yield new ApiVersion(Integer.parseInt(major));
      }
      case null -> {
        log.warn("build-info version unavailable — ApiVersion defaults to major 0");
        yield new ApiVersion(0);
      }
    };
  }

  /// i18n message source (`messages.properties`) — currently only consumed by the retired `ignored/` code.
  @Bean
  public MessageSource messageSource() {
    var messageSource = new ResourceBundleMessageSource();
    messageSource.setBasename("messages");
    messageSource.setDefaultEncoding("UTF-8");
    return messageSource;
  }

  /// SpEL-aware projection factory backing Spring Data's interface-projection repo methods.
  @Bean
  public ProjectionFactory projectionFactory() {
    return new SpelAwareProxyProjectionFactory();
  }

  /* Async & Scheduling *****************************/

  // Boot builds the `@Async` executor and the `@Scheduled` scheduler, virtual-thread-backed
  // (`spring.threads.virtual.enabled`); we only add security-context delegation and an error handler on top
  // to investigate using inheritablethreadlocal SecurityContextHolderStrategy in future and drop
  // the decorator if possible

  /// Carries the submitting thread's `SecurityContext` onto every `@Async` and scheduled task.
  @Bean
  public TaskDecorator securityContextTaskDecorator() {
    // a scheduled task has no caller, so it starts with an empty context
    return DelegatingSecurityContextRunnable::new;
  }

  /// Logs + tracks uncaught `@Scheduled` exceptions (replaces log-and-suppress).
  @Bean
  public SimpleAsyncTaskSchedulerCustomizer schedulerErrorHandler() {
    return scheduler -> scheduler.setErrorHandler(t -> {
      log.error("Scheduled task failed", t);
      analytics.getObject().captureException(t, "scheduled");
    });
  }

  /// Track uncaught exceptions from void `@Async` methods (e.g. notification listeners); the default only logs.
  @Bean
  public AsyncConfigurer asyncConfigurer() {
    return new AsyncConfigurer() {
      @Override
      public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (ex, method, params) -> {
          log.error("Async method {} failed", method, ex);
          analytics.getObject().captureException(ex, "async", Map.of("method", method.getName()));
        };
      }
    };
  }

  // Alternative to the decorator above — an inheritable-ThreadLocal strategy would remove the
  // need for it, per the note there.
  //  @Bean
  //  SecurityContextHolderStrategy securityContextHolderStrategy() {
  //    return new InheritableThreadLocalSecurityContextHolderStrategy();
  //  }

  /// The precompiled prompt templates; `${}` does not escape.
  @Bean
  public Templates jteTemplates() {
    return new StaticTemplates();
  }

  /// The precompiled public HTML pages; `${}` escapes HTML.
  @Bean
  public WebTemplates webTemplates() {
    return new StaticWebTemplates();
  }

  //  @Bean
  //  public CommonsRequestLoggingFilter logFilter() {
  //    var filter = new CommonsRequestLoggingFilter();
  //    filter.setIncludeQueryString(true);
  //    filter.setIncludePayload(true);
  //    filter.setMaxPayloadLength(10000);
  //    filter.setIncludeHeaders(true);
  //    return filter;
  //  }

}
