abstract class BaseConfig {
  apiUrl = "/";
  abstract env: Environment;
  /// Debug build (dev + test, never production) — gates remote telemetry capture opt-out + log shipping.
  enableDebug = !import.meta.env.PROD;

  get isLocal(): boolean {
    return this.env === "local";
  }

  /// Deployed to Cloud.
  get isCloud(): boolean {
    return this.env === "cloud";
  }

  createApiUrl(path: string): string {
    return `${this.apiUrl}${path}`;
  }
}

class LocalConfig extends BaseConfig {
  env: Environment = "local";
}

class TestConfig extends BaseConfig {
  env: Environment = "test";
}

class CloudEnvConfig extends BaseConfig {
  env: Environment = "cloud";
}

/// Hostname-driven so one bundle ships to all envs. Test mode is `MODE` since vitest has no window.
function setupConfig(): BaseConfig {
  if (import.meta.env.MODE === "test") {
    return new TestConfig();
  }
  const host = window.location.hostname;
  if (host.endsWith("pumpup.com")) {
    return new CloudEnvConfig();
  }
  return new LocalConfig();
}

export const config = setupConfig();
