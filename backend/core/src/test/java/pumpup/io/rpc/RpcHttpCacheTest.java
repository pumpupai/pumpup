package pumpup.io.rpc;

import module java.base;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import pumpup.BaseIntegrationTest;
import pumpup.Backend;
import pumpup.domain.auth.User;
import pumpup.infra.auth.AuthUtils;

import static org.assertj.core.api.Assertions.assertThat;

/// Real-HTTP check of the RPC cache headers: a shared query is publicly cacheable with no build hash; any other
/// query keeps Spring Security's `no-store`.
// the same context as HitlEndpointTest, so it is reused
@SpringBootTest(classes = Backend.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.ssl.enabled=false", "jrpc.sse-keep-alive-interval=PT0.2S" })
@Import(HitlEndpointTest.TestBeans.class)
class RpcHttpCacheTest extends BaseIntegrationTest {

  @Value("${local.server.port}")
  private int port;

  private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  /// A signed-in user as the server-side caller.
  @BeforeEach
  void setUp() {
    var tenant = mkTenant("org_test", "Test Org");
    var user = userRepository.save(User.create("user_ext", "jane@example.com", "Jane Doe"));
    HitlEndpointTest.TestBeans.AUTH.set(AuthUtils.getAuthFromUser(user, tenant));
  }

  @Test
  void theProviderListIsPubliclyCachedWithNoBuildHash() throws Exception {
    var res = doQuery("mcpConnections.providers");

    assertThat(res.statusCode()).as("body: %s", res.body()).isEqualTo(200);
    assertThat(res.headers().allValues("Cache-Control")).containsExactly("max-age=21600, public");
    assertThat(res.headers().firstValue("X-FE-Build-Hash")).isEmpty();
  }

  @Test
  void anyOtherQueryIsNotCached() throws Exception {
    var res = doQuery("mcpConnections.list");

    assertThat(res.statusCode()).as("body: %s", res.body()).isEqualTo(200);
    assertThat(res.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
    assertThat(res.headers().firstValue("X-FE-Build-Hash")).isPresent();
  }

  /// GET one `Unit`-input query.
  private HttpResponse<String> doQuery(String procedure) throws Exception {
    var input = URLEncoder.encode("{}", StandardCharsets.UTF_8);
    var uri = URI.create("http://localhost:%d/rpc/%s?input=%s".formatted(port, procedure, input));
    var req = HttpRequest.newBuilder(uri).GET().build();
    return http.send(req, HttpResponse.BodyHandlers.ofString());
  }
}
