package pumpup.infra.config;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import jakarta.servlet.Filter;
import org.springaicommunity.mcp.security.client.sync.config.McpClientOAuth2Configurer;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.cimd.web.OAuth2CimdEndpointFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.AuditorAware;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationCodeGrantFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

import pumpup.common.auth.Role;
import pumpup.infra.auth.ApiErrorEntryPoint;
import pumpup.infra.auth.ApiKeyVerifier;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.SpaAuthConfigurer;
import pumpup.infra.auth.SystemPrincipal;
import pumpup.infra.auth.SpaUserPrincipal;
import pumpup.infra.auth.oauth2client.McpConnectionAuthorizedClientService;
import pumpup.infra.auth.oauth2client.InMemoryAuthorizationRequestRepository;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.auth.sandbox.SandboxPrincipal;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.properties.PUConfigProps;
import com.pumpup.jrpc.api.AuthContext;
import com.pumpup.jrpc.spring.AuthContextFactory;

/// Spring Security config: the three caller-kind filter chains (ordering is load-bearing — see the note
/// above the chain beans), method security, and the shared decoder/CORS/audit wiring they use.
/// - (Deprecated) WA-based auth using One-Time Tokens for passwords
/// - see [ignored.infra.config.AuthConfigOldChains] and [ignored.infra.auth.db.PUUserDetailsService] for the
///   retired B2B GSuite/MS AD JWT login path
///
/// Notes on Spring Security's JWT support, which the chains use:
/// - `JwtAuthenticationProvider` is an `AuthenticationProvider` that uses a `JwtDecoder` and a
///   `JwtAuthenticationConverter` to authenticate a JWT
/// - the `Authentication` it returns is a `JwtAuthenticationToken`, whose principal is the `Jwt` the configured
///   `JwtDecoder` returned
/// - that `JwtAuthenticationToken` is set on the `SecurityContextHolder`
@Slf4j
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class AuthConfig {

  /// Toggles Spring Security's own filter-chain debug logging from config — verbose, dev-only.
  @Bean
  public WebSecurityCustomizer webSecurityCustomizer(PUConfigProps configProps) {
    return (web) -> web.debug(configProps.springSecurityDebugEnabled());
  }

  /// Password hashing for any surface still doing password auth — BCrypt at strength 12, above the
  /// framework's own default of 10.
  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(12);
  }

  /// Enables `{placeholder}` templating in composed method-security annotations
  /// (e.g. [pumpup.infra.auth.RequiresRole]). Static — must initialize before method-security advice.
  @Bean
  static AnnotationTemplateExpressionDefaults templateExpressionDefaults() {
    return new AnnotationTemplateExpressionDefaults();
  }

  /// ADMIN implies MEMBER. An ungated method admits both. Method security autowires this bean itself — no
  /// expression handler needed.
  @Bean
  static RoleHierarchy roleHierarchy() {
    return RoleHierarchyImpl.withDefaultRolePrefix()
        .role(Role.ADMIN.name()).implies(Role.MEMBER.name())
        .build();
  }

  /// Placeholder strategy for auth services that need the bean directly.
  /// TODO: investigate an inheritable-ThreadLocal strategy in future and drop `AppConfig`'s security-context decorator.
  @Bean
  @Primary
  public SecurityContextHolderStrategy securityContextHolderStrategy() {
    return SecurityContextHolder.getContextHolderStrategy();
  }

  /// Publishes Spring Security authentication success/failure as `ApplicationEvent`s.
  @Bean
  public AuthenticationEventPublisher authenticationEventPublisher(
      ApplicationEventPublisher applicationEventPublisher) {
    return new DefaultAuthenticationEventPublisher(applicationEventPublisher);
  }

  /// CORS policy for credentialed cross-origin requests — the app's configured domains.
  @Bean
  CorsConfigurationSource corsConfigurationSource(PUConfigProps props) {
    var config = new CorsConfiguration();
    config.setAllowCredentials(true);
    config.setAllowedOrigins(props.appDomains());
    config.setAllowedHeaders(List.of("*"));
    config.setAllowedMethods(List.of("*"));

    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", config);
    return source;
  }

  /// Resolves `@CreatedBy`/`@LastModifiedBy` audit values from the current security principal, or `"anonymous"`.
  @Bean
  public AuditorAware<String> auditorProvider() {
    // TODO - just fucking with optional style - really should be an if tbh
    return () -> Optional
        .ofNullable(SecurityContextHolder.getContext().getAuthentication())
        .map(Principal::getName)
        .or(() -> Optional.of("anonymous"));
  }

  /// Builds the per-request `AuthContext` the RPC dispatcher passes to procedure methods, from the principal
  /// Spring Security already placed in `SecurityContextHolder`: the SPA user on `/rpc/**`, the sandbox call on
  /// `/sandbox/**`.
  @Bean
  public AuthContextFactory authContextFactory() {
    // local AuthContext impl — only this factory builds one, so it lives right where it's used
    record PUAuthContext(String userId, String extUserId,
        String email, String name, String orgId, String extOrgId, String orgName,
        Set<String> roles) implements AuthContext {
    }

    return req -> switch (AuthUtils.getPrincipal()) {
      case SpaUserPrincipal p -> {
        var roles = p.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .filter(Objects::nonNull)
            .filter(a -> a.startsWith("ROLE_"))
            .collect(Collectors.toSet());
        yield new PUAuthContext(p.userId().toHexString(), p.extUserId(),
            p.email(), p.fullName(), p.tenantId().toHexString(), p.extTenantId(), p.orgName(), roles);
      }
      // no user and no roles: the endpoints act for the principal's run
      case SandboxPrincipal p -> new PUAuthContext(SystemPrincipal.SYSTEM_USER_ID.toHexString(), p.extUserId(),
          "", p.getName(), p.tenantId().toHexString(), p.extTenantId(), "", Set.of());
      default -> throw new IllegalStateException("no RPC auth context for this principal kind");
    };
  }

  /* Filter Chains ****************************************************/

  // Evaluated in ascending @Order, first matching securityMatcher wins, so the narrow caller-specific chains
  // (api/spa) must come before the broad public/deny catch-alls.

  /// Every request on the sandbox port ([SandboxConnector]): the sandbox RPC surface on `/sandbox/**`, which Python
  /// in a `Bash` container calls with its call's token ([SandboxGrants]); every other path is refused.
  @Bean
  @Order(0)
  public SecurityFilterChain sandboxFilterChain(HttpSecurity http, SandboxGrants grants, SandboxConnector connector)
      throws Exception {
    return http
        .securityMatcher(connector::isOnPort)
        .authorizeHttpRequests(authorize -> authorize
            .requestMatchers("/sandbox/**").authenticated()
            .anyRequest().denyAll())
        .oauth2ResourceServer(oauth2 -> oauth2
            .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
            .opaqueToken(token -> token.introspector(grants)))
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// Agent webhook URLs on `/api/webhooks/trigger/**` — anonymous here: `TriggerController` checks each call against
  /// the agent's own mode (`WebhookTriggerService`), an org API key among them.
  @Bean
  @Order(1)
  public SecurityFilterChain webhookTriggerFilterChain(HttpSecurity http) throws Exception {
    return http
        .securityMatcher("/api/webhooks/trigger/**")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// Org-key surface — `/api/**`; serves nothing since the trigger moved to its own chain, kept for the next API.
  /// Opaque org-scoped API keys via the resource server's introspection support ([ApiKeyHandler]).
  @Bean
  @Order(2)
  public SecurityFilterChain publicApiFilterChain(HttpSecurity http, ApiKeyVerifier apiKeyVerifier,
      ObjectMapper objectMapper) throws Exception {
    var entryPoint = new ApiErrorEntryPoint(objectMapper,
        _ -> "Missing, invalid, revoked, or expired API key", null);
    return http
        .securityMatcher("/api/**")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2
            .authenticationEntryPoint(entryPoint)
            .opaqueToken(token -> token.introspector(apiKeyVerifier)))
        .cors(Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// Runtime SPA config on `/public/config.json` — anonymous and never cached (ahead of `/public/**`'s 2-minute cache).
  @Bean
  @Order(3)
  public SecurityFilterChain publicConfigFilterChain(HttpSecurity http) throws Exception {
    return http
        .securityMatcher("/public/config.json")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .cors(Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// Public HTML pages on `/public/**`, such as a form's public link — anonymous, with a 2-minute public cache, and
  /// any site may embed them. The CSP allows only our own assets, blades.css, Google Fonts and the Turnstile widget.
  @Bean
  @Order(4)
  public SecurityFilterChain publicPagesFilterChain(HttpSecurity http) throws Exception {
    var csp = "default-src 'none'; style-src 'self' https://cdn.jsdelivr.net https://fonts.googleapis.com; "
        + "font-src https://fonts.gstatic.com; script-src 'self' https://challenges.cloudflare.com; "
        + "frame-src https://challenges.cloudflare.com; img-src 'self' data:; form-action 'self'; "
        + "base-uri 'none'";
    // the pages hold nothing per visitor, so Cloud CDN may serve them for 2 minutes; POSTs are never cached
    var cacheControl = new StaticHeadersWriter("Cache-Control", "public, max-age=120");
    return http
        .securityMatcher("/public/**")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        // no frame-ancestors and no X-Frame-Options: a site may put the form in an iframe
        .headers(headers -> headers.contentSecurityPolicy(c -> c.policyDirectives(csp))
            .frameOptions(HeadersConfigurer.FrameOptionsConfig::disable)
            .cacheControl(HeadersConfigurer.CacheControlConfig::disable)
            .addHeaderWriter(cacheControl))
        // no cookies or session on these pages, so nothing for a cross-site post to ride on
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// SPA endpoints on `/rest/**`, `/rpc/**`, `/web/**` — session-JWT authenticated ([SpaUserHandler]).
  @Bean
  @Order(5)
  public SecurityFilterChain apiFilterChain(HttpSecurity http, SpaAuthConfigurer spaAuthConfigurer) throws Exception {
    return http
        .securityMatcher("/rest/**", "/rpc/**", "/web/**")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2
            //.bearerTokenResolver(gsuiteTokenResolver)
            // force returning a bare 401 so SPA auth kicks in; no `WWW-Authenticate` detail on why the token failed
            .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
            .jwt(jwtConfigurer -> jwtConfigurer.decoder(spaAuthConfigurer.spaJwtDecoder())
                .jwtAuthenticationConverter(spaAuthConfigurer.spaJwtAuthenticationConverter())))
        .cors(Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// Consent callback for provider MCP servers (`connections.*`) plus our CIMD document. Anonymous: the browser
  /// comes back from the provider by top-level navigation; the `state` of a consent we started is the guard.
  @Bean
  @Order(6)
  public SecurityFilterChain mcpClientOAuthFilterChain(HttpSecurity http, EnvService envService,
      InMemoryAuthorizationRequestRepository pendingRequests, McpConnectionAuthorizedClientService authorizedClients,
      @Qualifier("oauthRelayFilter") ObjectProvider<Filter> relayFilter)
      throws Exception {
    // the library's token client stays (`resource` on the code exchange); the anonymous callback saves to our store
    var mcpClient = McpClientOAuth2Configurer.mcpClientOAuth2()
        // the CIMD document names our public origin, not the request's host
        .baseUrl(envService.getServerDomain())
        // no RFC 9207 `iss` check: our registrations carry no issuer, so a server that sends `iss` would fail
        .issParameterValidation(false)
        .oauth2Client(oauth2 -> oauth2
            .authorizationCodeGrant(grant -> grant.authorizationRequestRepository(pendingRequests))
            .authorizedClientRepository(authorizedClients))
        // the configurer has no setting for the client name the consent screen shows
        .withObjectPostProcessor(new ObjectPostProcessor<OAuth2CimdEndpointFilter>() {
          @Override
          public <O extends OAuth2CimdEndpointFilter> O postProcess(O filter) {
            filter.setMetadataCustomizer(doc -> {
              doc.put("client_name", "Pump Up");
              doc.put("client_uri", envService.getAppDomain());
            });
            return filter;
          }
        });
    // Cloud only: the build that relays pre-registered callbacks supplies this filter
    relayFilter.ifAvailable(f -> http.addFilterBefore(f, OAuth2AuthorizationCodeGrantFilter.class));
    return http
        .securityMatcher("/authorize/oauth2/code/**", "/*/client-id-metadata.json")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .with(mcpClient, Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// Public-facing endpoints (webhooks, static assets, health/info, …) — must be listed explicitly here,
  /// nothing is public by default.
  @Bean
  @Order(7)
  public SecurityFilterChain publicFilterChain(HttpSecurity http) throws Exception {
    return http
        // only allow specific matches for the chain in general, then allow all on everything matched
        .securityMatcher(
            "/favicon.ico", "/site.webmanifest", "/robots.txt", "/static/**",
            "/actuator/health/**",
            "/webhooks/**",
            "/error")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .cors(Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.NEVER))
        .build();
  }

  /// Explicit deny on `/deny/**`, and on the sandbox surface off the sandbox port (the sandbox chain takes that port
  /// first) — the broader "deny everything else" catch-all is commented out below.
  @Bean
  @Order(8)
  public SecurityFilterChain denyFinalFilterChain(HttpSecurity http) throws Exception {
    return http
        .securityMatcher("/deny/**", "/sandbox/**")
        //.securityMatcher(AnyRequestMatcher.INSTANCE)
        .authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll())
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

  /// SPA shell and its static files — everything no chain above matched. Public as before; it exists so these
  /// responses get the security headers (HSTS, nosniff, frame deny, CSP) the other chains already send.
  @Bean
  @Order(9)
  public SecurityFilterChain spaShellFilterChain(HttpSecurity http) throws Exception {
    return http
        .securityMatcher(AnyRequestMatcher.INSTANCE)
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .headers(headers -> headers.contentSecurityPolicy(
            csp -> csp.policyDirectives("frame-ancestors 'none'; object-src 'none'; base-uri 'self'")))
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }

}
