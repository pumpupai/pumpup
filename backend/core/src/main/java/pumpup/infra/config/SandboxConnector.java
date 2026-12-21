package pumpup.infra.config;

import module java.base;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.catalina.connector.Connector;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

import com.pumpup.jrpc.spring.RpcConfigProperties;
import pumpup.infra.config.properties.AgentProps;

/// The sandbox RPC port: a second Tomcat connector, which sandbox containers call. It serves the same app as the
/// main port; `AuthConfig.sandboxFilterChain` limits it to the sandbox surface.
@Component
public class SandboxConnector implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {

  private final Connector connector = new Connector();
  private final String rpcHost;
  private final String basePath;

  public SandboxConnector(AgentProps props, RpcConfigProperties rpc) {
    connector.setPort(props.sandbox().rpcPort());
    rpcHost = props.sandbox().rpcHost();
    basePath = rpc.surfaces().get("sandbox");
  }

  @Override
  public void customize(TomcatServletWebServerFactory factory) {
    factory.addAdditionalConnectors(connector);
  }

  /// The bound port: the configured one, or the one picked for a configured `0`.
  public int port() {
    return connector.getLocalPort();
  }

  /// The sandbox surface's base URL as a container sees it.
  public String url() {
    return "http://%s:%d%s".formatted(rpcHost, port(), basePath);
  }

  /// Whether `req` came in on the sandbox port.
  public boolean isOnPort(HttpServletRequest req) {
    return req.getLocalPort() == port();
  }
}
