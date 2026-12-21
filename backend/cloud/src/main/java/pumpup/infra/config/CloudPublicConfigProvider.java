package pumpup.infra.config;

import module java.base;
import org.springframework.stereotype.Component;

import pumpup.io.rest.PublicConfigProvider;

/// Runtime SPA config for the hosted cloud deployment.
@Component
public class CloudPublicConfigProvider implements PublicConfigProvider {
  private static final PublicConfig CONFIG = new PublicConfig(
      "cloud",
      new Features(true, true, true));

  @Override
  public PublicConfig get() {
    return CONFIG;
  }
}
