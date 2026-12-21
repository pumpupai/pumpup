package pumpup.core.integration;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.properties.PUConfigProps;

import static org.junit.jupiter.api.Assertions.*;

class McpUrlsTest {

  private static McpUrls mkMcpUrls(boolean testMode, List<String> allowedPrivateHosts) {
    var env = new MockEnvironment();
    if (testMode)
      env.setActiveProfiles("test");
    var props = new PUConfigProps(List.of("http://localhost:5173"), "http://localhost:8080", "", "", false, 0, 0,
        allowedPrivateHosts);
    return new McpUrls(new EnvService(env, props));
  }

  /// Only a public https host passes: plain http, every private / local address family, an unresolvable host
  /// and garbage are all 400s. `1.1.1.1` needs no DNS. With loopback allowed, only a loopback host may be http.
  @Test
  void onlyPublicHttpsPasses() {
    var prod = mkMcpUrls(false, List.of());
    var test = mkMcpUrls(true, List.of());
    var rejected = List.of("http://mcp.example.com/mcp", "https://localhost/mcp", "https://127.0.0.1/mcp",
        "https://10.0.0.1/mcp", "https://192.168.1.1/mcp", "https://169.254.169.254/computeMetadata",
        "https://0.0.0.0/mcp", "https://no-such-host.invalid/mcp", "not a url");
    for (var url : rejected)
      assertThrows(ValidationException.class, () -> prod.assertPublicHttps(url), url);
    assertDoesNotThrow(() -> prod.assertPublicHttps("https://1.1.1.1/mcp"));
    assertDoesNotThrow(() -> test.assertPublicHttps("http://localhost:1234/mcp"));
    assertThrows(ValidationException.class, () -> test.assertPublicHttps("http://10.0.0.1/mcp"));
  }

  /// Allowlisted private hosts permit private IPs and plain http, while unlisted RFC 1918 addresses stay blocked.
  @Test
  void allowedPrivateHostsPermitsMatchedHostsOnly() {
    var exact = mkMcpUrls(false, List.of("10.0.0.1", "localhost"));
    assertDoesNotThrow(() -> exact.assertPublicHttps("http://10.0.0.1:8080/mcp"));
    assertDoesNotThrow(() -> exact.assertPublicHttps("https://10.0.0.1/mcp"));
    assertDoesNotThrow(() -> exact.assertPublicHttps("http://localhost:3000/mcp"));
    assertThrows(ValidationException.class, () -> exact.assertPublicHttps("http://192.168.1.1/mcp"));
    assertThrows(ValidationException.class, () -> exact.assertPublicHttps("ftp://10.0.0.1/mcp"));

    var wildcard = mkMcpUrls(false, List.of("10.0.*"));
    assertDoesNotThrow(() -> wildcard.assertPublicHttps("http://10.0.0.42/mcp"));
    assertThrows(ValidationException.class, () -> wildcard.assertPublicHttps("http://10.1.0.1/mcp"));

    var any = mkMcpUrls(false, List.of("*"));
    assertDoesNotThrow(() -> any.assertPublicHttps("http://192.168.1.1/mcp"));
  }

  /// The label is the registry key when there is one, else the second-level host label; always `[a-z0-9_]`.
  @Test
  void labelFromKeyOrHost() {
    assertEquals("linear", McpUrls.mkLabel("linear", "https://mcp.linear.app/mcp"));
    assertEquals("cloudflare_bindings",
        McpUrls.mkLabel("cloudflare-bindings", "https://bindings.mcp.cloudflare.com/mcp"));
    assertEquals("netlify", McpUrls.mkLabel(null, "https://netlify-mcp.netlify.app/mcp"));
    assertEquals("atlassian", McpUrls.mkLabel(null, "https://mcp.atlassian.com/v1/mcp"));
    assertEquals("my_corp", McpUrls.mkLabel(null, "https://mcp.My-Corp.io/"));
  }
}
