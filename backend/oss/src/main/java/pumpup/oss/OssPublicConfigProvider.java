package pumpup.oss;

import module java.base;

import org.springframework.stereotype.Component;

import pumpup.io.rest.PublicConfigProvider;

/// Runtime SPA config for OSS deployments.
@Component
public class OssPublicConfigProvider implements PublicConfigProvider {

  private static final PublicConfig CONFIG = new PublicConfig("oss", new Features(false, false, false));

  @Override
  public PublicConfig get() {
    return CONFIG;
  }
}
