package pumpup.infra.config;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import io.micrometer.observation.ObservationPredicate;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.AbstractAccessLogValve;
import org.apache.coyote.http2.Http2Protocol;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.ApiVersionConfigurer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.WebContentInterceptor;
import org.springframework.web.servlet.resource.EncodedResourceResolver;
import org.springframework.web.servlet.resource.PathResourceResolver;

//import pumpup.infra.cache.UserCacheDataResolver;
import pumpup.infra.config.AppConfig.ApiVersion;
import pumpup.infra.config.components.ApiVersionInterceptor;
import pumpup.infra.config.components.BuildVersionInterceptor;

/// Web MVC config: argument resolvers, interceptors, and SPA static-resource serving
/// with tiered cache headers + history-router fallback to `index.html`.
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

  // user cache is parked in ignored/infra/cache
  //private final UserCacheDataResolver userCacheDataResolver;
  private final ApiVersionInterceptor apiVersionInterceptor;
  private final BuildVersionInterceptor buildVersionInterceptor;
  private final ApiVersion apiVersion;

  private static final CacheControl IMMUTABLE = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();
  private static final CacheControl SEMI_STATIC = CacheControl.maxAge(Duration.ofDays(7)).cachePublic();
  /// Shell is `no-cache` and carries no validator, so every load fetches it in full and a reload picks up a new
  /// deploy — a `max-age` window serves the stale shell un-revalidated.
  private static final CacheControl SHELL = CacheControl.noCache().cachePublic();
  /// RPC queries whose answer is the same for every caller until a deploy; public, so Cloud CDN serves them too.
  private static final CacheControl RPC_SHARED = CacheControl.maxAge(Duration.ofHours(6)).cachePublic();
  private static final String[] RPC_SHARED_PATHS = { "/rpc/mcpConnections.providers" };

  /// Inject `UserCacheData` directly into controller methods.
  @Override
  public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
    //resolvers.add(userCacheDataResolver);
  }

  /// `BuildVersionInterceptor` stamps the FE build-hash on RPC responses; `ApiVersionInterceptor` enforces the
  /// required `X-API-Version` header on the agent API; the shared RPC queries get their `Cache-Control`.
  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    // a cached response would carry an old build hash after a deploy and show the update banner by mistake
    registry.addInterceptor(buildVersionInterceptor).addPathPatterns("/rpc/**").excludePathPatterns(RPC_SHARED_PATHS);
    registry.addInterceptor(apiVersionInterceptor).addPathPatterns("/api/**");
    var rpcShared = new WebContentInterceptor();
    rpcShared.addCacheMapping(RPC_SHARED, RPC_SHARED_PATHS);
    registry.addInterceptor(rpcShared).addPathPatterns(RPC_SHARED_PATHS);
  }

  /// Header-carried API versioning (`X-API-Version` = product major). Optional globally — `required`
  /// here would 400 `/rpc/**`; presence on `/api/**` is [ApiVersionInterceptor]'s job.
  @Override
  public void configureApiVersioning(ApiVersionConfigurer configurer) {
    configurer.useRequestHeader(ApiVersion.HEADER)
        .setVersionRequired(false)
        .addSupportedVersions(apiVersion.value());
  }

  /// Tiered static-resource caching: hashed bundles immutable, semi-static 7d, SPA shell always-revalidate.
  /// Catch-all falls back to `index.html` for extensionless paths so SPA history routes deep-link.
  @Override
  public void addResourceHandlers(ResourceHandlerRegistry r) {
    // Serve `.br` siblings (emitted by vite-plugin-compression2) when client accepts brotli.
    // Without this, Tomcat re-compresses the original as gzip on the fly.
    r.addResourceHandler("/assets/**")
        .addResourceLocations("classpath:/static/assets/")
        .setCacheControl(IMMUTABLE)
        .resourceChain(true)
        .addResolver(new EncodedResourceResolver())
        .addResolver(new PathResourceResolver());

    r.addResourceHandler("/static/**")
        .addResourceLocations("classpath:/static/static/")
        .setCacheControl(SEMI_STATIC);

    // the public pages' stylesheet (`jte-web`), owned by the backend rather than the SPA build
    r.addResourceHandler("/public/assets/**")
        .addResourceLocations("classpath:/public-web/")
        .setCacheControl(SEMI_STATIC);

    r.addResourceHandler("/favicon.ico", "/robots.txt", "/logo.png")
        .addResourceLocations("classpath:/static/")
        .setCacheControl(SEMI_STATIC);

    r.addResourceHandler("/**")
        .addResourceLocations("classpath:/static/")
        .setCacheControl(SHELL)
        // the image gives every file one fixed date, so a `Last-Modified` check would answer 304 after a deploy
        .setUseLastModified(false)
        .resourceChain(true)
        .addResolver(new PathResourceResolver() {
          @Override
          protected @Nullable Resource getResource(String resourcePath, Resource location) throws IOException {
            if (resourcePath.isEmpty())
              return new ClassPathResource("static/index.html");
            var req = location.createRelative(resourcePath);
            if (req.exists() && req.isReadable())
              return req;
            // typo'd assets (have a `.`) 404 instead of masking as the SPA shell.
            return resourcePath.contains(".") ? null : new ClassPathResource("static/index.html");
          }
        });
  }

  /// Route the bare `/` through the catch-all so it gets the same shell + cache headers as `/index.html`.
  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    registry.addViewController("/").setViewName("forward:/index.html");
  }

  /// Tomcat connector tweaks for h2c behind the TLS-terminating GFE.
  @Bean
  WebServerFactoryCustomizer<TomcatServletWebServerFactory> connectorCustomizer() {
    return factory -> factory.addConnectorCustomizers(connector -> {
      for (var protocol : connector.findUpgradeProtocols())
        if (protocol instanceof Http2Protocol http2) {
          // accept the forwarded `:scheme=https` on our cleartext connector (else Tomcat RSTs every stream →
          // overhead-closes the connection)
          http2.setAllowSchemeMismatch(true);
          // hold idle connections past the GFE's fixed 600s keepalive so it never reuses one the backend just closed
          http2.setKeepAliveTimeout(620_000);
          // Tomcat 11.0.24 returns an SSE stream's request to its global pool un-recycled when a keep-alive write
          // fails after a client RST — the next stream on any connection then 500s (LiveEndpointTest drop test)
          http2.setDiscardRequestsAndResponses(true);
        }
    });
  }

  /// Per-request access log with Tomcat's own time, to split app time from the LB's latency.
  @Bean
  WebServerFactoryCustomizer<TomcatServletWebServerFactory> accessLogCustomizer() {
    return factory -> factory.addEngineValves(new Slf4jAccessLogValve());
  }

  /// Tomcat's access log lines to the `access` logger, since only logback reaches Cloud Logging.
  @Slf4j(topic = "access")
  static final class Slf4jAccessLogValve extends AbstractAccessLogValve {

    Slf4jAccessLogValve() {
      // Tomcat 10+: %{ms}T is processing time (%D is µs), %F time to commit; the GFE's trace header joins the LB log
      setPattern("\"%r\" %s %b %{ms}Tms commit=%Fms %{X-Cloud-Trace-Context}i");
    }

    /// Skips actuator requests — the readiness probe would otherwise fill the log.
    @Override
    public void log(Request request, Response response, long time) {
      if (!request.getRequestURI().startsWith("/actuator"))
        super.log(request, response, time);
    }

    @Override
    protected void log(CharArrayWriter message) {
      log.info(message.toString());
    }
  }

  /// No traces for actuator requests — the uptime check would otherwise fill Cloud Trace.
  @Bean
  ObservationPredicate skipActuatorObservations() {
    return (_, context) -> !(context instanceof ServerRequestObservationContext request
        && request.getCarrier() instanceof HttpServletRequest carrier
        && carrier.getRequestURI().startsWith("/actuator"));
  }
}
