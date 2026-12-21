package pumpup.io.api.misc;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import pumpup.infra.auth.PUPrincipal;

/// Dev-only sample endpoints — not part of the product; local dev and test profiles only. Lives under
/// `/web/test/**`, not `/api/**` (unserved), despite the package.
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/web/test")
@Profile({ "local", "test" })
public class TestController {
  private final AtomicLong counter = new AtomicLong();
  /// `@Lazy` — defer the Vertex/GenAI chain off the boot path (dev-only bean would otherwise force it).
  @Lazy
  private final ChatModel chatModel;
  @Lazy
  private final ChatClient.Builder chatClientBuilder;
  private final ObjectMapper objectMapper;

  /// Response payload for [#hello].
  record Greeting(long id, String content) {
  }

  /// Trivial counter+echo smoke test.
  @GetMapping("/hello")
  public Greeting hello(@RequestParam(value = "name", defaultValue = "World") String name) {
    return new Greeting(counter.incrementAndGet(), "Hello, %s!".formatted(name));
  }

  /// Echoes the servlet [Principal]'s name — a raw-auth smoke test, distinct from the [PUPrincipal] check below.
  @GetMapping("/greetings")
  public String greetings(Principal user) {
    return "Greetings %s from Spring Boot!".formatted(user.getName());
  }

  /// Prints the resolved [PUPrincipal] name/tenant — smoke test for the JWT-to-principal wiring.
  @GetMapping("/current-user")
  public String getCurrentUser(@AuthenticationPrincipal PUPrincipal user) {
    log.info("Getting current user details for {} at {}", user.getName(), user.tenantId());
    return user.getName();
  }

  /// Chat-model smoke test: forces a JSON reply and re-parses it back into a map.
  @SneakyThrows
  @GetMapping("/ai/generate")
  public Map<String, Object> generate(
      @RequestParam(value = "message", defaultValue = "Tell me a joke") String message) {
    var msg = "%s as json".formatted(message);
    var res = chatModel.call(msg);
    return Map.of("generation", objectMapper.readValue(res, Map.class));
  }

  /// [ChatClient] fluent-API smoke test; never returns null.
  @GetMapping("/ai/client")
  String generation(String userInput) {
    var chatClient = chatClientBuilder.build();
    var content = chatClient.prompt()
        .user(userInput)
        .call()
        .content();
    return Objects.requireNonNullElse(content, "");
  }
}
