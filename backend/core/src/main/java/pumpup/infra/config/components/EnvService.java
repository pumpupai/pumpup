package pumpup.infra.config.components;

import module java.base;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import pumpup.infra.config.properties.PUConfigProps;

/// Deployment-environment metadata + access to the bound `PUConfigProps` record. Inject this instead of
/// `Environment` / `PUConfigProps` when the caller needs env-aware behaviour.
@Component
public class EnvService {
  /// Control Plane origin that relays pre-registered MCP OAuth callbacks to each tenant's server.
  public static final String OAUTH_RELAY_BASE_URL = "https://cloud.pumpup.com";

  private final Environment environment;
  public final PUConfigProps config;

  public EnvService(Environment environment, PUConfigProps config) {
    this.environment = environment;
    this.config = config;
  }

  /// True on a deployed tenant pod (`cloud` profile).
  public boolean isCloudEnv() {
    return environment.matchesProfiles("cloud");
  }

  public boolean inTestMode() {
    return environment.matchesProfiles("test");
  }

  /// Backend origin, optionally via ngrok if configured.
  public String getServerDomain() {
    return config.ngrokDomain().isBlank() ? config.backendDomain() : config.ngrokDomain();
  }

  /// Frontend origin — the first of the configured app domains.
  public String getAppDomain() {
    return config.appDomains().getFirst();
  }
}
