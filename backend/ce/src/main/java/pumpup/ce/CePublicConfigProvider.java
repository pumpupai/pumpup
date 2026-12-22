package pumpup.ce;

import module java.base;

import org.springframework.stereotype.Component;

import pumpup.io.rest.PublicConfigProvider;

/// Runtime SPA config for CE deployments.
@Component
public class CePublicConfigProvider implements PublicConfigProvider {

  private static final PublicConfig CONFIG = new PublicConfig("ce", new Features(false, false, false));

  @Override
  public PublicConfig get() {
    return CONFIG;
  }
}
