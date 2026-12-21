package pumpup.infra.config;

import module java.base;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneClientFactory;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

/// Exposes the typed [ControlPlaneApi] HTTP client for this tenant pod.
@Configuration(proxyBeanMethods = false)
public class ControlPlaneConfig {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  // Above Control Plane's 10s Clerk SDK retry cap so the pod does not abort mid-retry
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

  /// Builds the per-tenant [ControlPlaneApi] proxy using configured base URL and rotating token file.
  @Bean
  public ControlPlaneApi controlPlaneApi(RestClient.Builder restClientBuilder, ControlPlaneProps props) {
    var tokenFile = props.tokenFile();
    return ControlPlaneClientFactory.create(
        restClientBuilder,
        props.baseUrl(),
        () -> readTokenFile(tokenFile),
        CONNECT_TIMEOUT,
        READ_TIMEOUT);
  }

  /// Reads the current projected ServiceAccount JWT from disk on each request so kubelet rotations take effect.
  private static String readTokenFile(Path tokenFile) {
    try {
      return Files.readString(tokenFile).trim();
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to read Control Plane token file: %s".formatted(tokenFile), e);
    }
  }
}
