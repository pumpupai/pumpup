package pumpup.controlplane.contract;

import module java.base;

import java.net.http.HttpClient;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/// Builds a typed [ControlPlaneApi] proxy backed by Spring's [RestClient] with per-tenant bearer auth.
public final class ControlPlaneClientFactory {
  public static final String REQUEST_ID_HEADER = "X-Request-Id";

  private ControlPlaneClientFactory() {
  }

  /// Creates a [ControlPlaneApi] proxy configured with JDK HTTP connect/read timeouts and per-request bearer auth.
  public static ControlPlaneApi create(
      RestClient.Builder builder,
      String baseUrl,
      Supplier<String> tokenSupplier,
      Duration connectTimeout,
      Duration readTimeout) {
    var httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    var requestFactory = new JdkClientHttpRequestFactory(httpClient);
    requestFactory.setReadTimeout(readTimeout);
    return create(builder.requestFactory(requestFactory), baseUrl, tokenSupplier);
  }

  /// Creates a [ControlPlaneApi] proxy using the caller's pre-configured [RestClient.Builder] request factory.
  static ControlPlaneApi create(RestClient.Builder builder, String baseUrl, Supplier<String> tokenSupplier) {
    var client = builder
        .baseUrl(baseUrl)
        .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
        .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
        .requestInterceptor((request, body, execution) -> {
          // Read fresh token per request so kubelet projected SA JWT rotations take effect without restarting
          request.getHeaders().setBearerAuth(tokenSupplier.get());
          if (request.getHeaders().getFirst(REQUEST_ID_HEADER) == null) {
            request.getHeaders().set(REQUEST_ID_HEADER, UUID.randomUUID().toString());
          }
          return execution.execute(request, body);
        })
        .build();
    var proxyFactory = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build();
    return proxyFactory.createClient(ControlPlaneApi.class);
  }
}
