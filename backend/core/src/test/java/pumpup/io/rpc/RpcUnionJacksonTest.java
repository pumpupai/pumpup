package pumpup.io.rpc;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import com.pumpup.jrpc.api.RpcUnion;
import com.pumpup.jrpc.spring.RpcUnionJacksonModule;

import static org.assertj.core.api.Assertions.*;

/// Unit test for `RpcUnionJacksonModule` — a `@RpcUnion` sealed interface round-trips through a
/// Jackson 3 mapper with a `type` discriminator equal to the arm's simple name. No Spring / Mongo.
class RpcUnionJacksonTest {

  /// Test-only union: the three shapes `RpcUnionJacksonModule` must discriminate.
  @RpcUnion
  public sealed interface Decision permits Approve, Reject, Defer {
  }

  /// An arm carrying fields, to prove the discriminator sits alongside real data.
  public record Approve(String approver, long amount) implements Decision {
  }

  /// An arm carrying a single field.
  public record Reject(String reason) implements Decision {
  }

  /// A field-less arm, to prove the discriminator alone still serializes as a valid object.
  public record Defer() implements Decision {
  }

  /// Wrapper exercising the union as a nested field (the common DTO shape).
  public record Holder(Decision decision) {
  }

  private final JsonMapper mapper = JsonMapper.builder()
      .addModule(new RpcUnionJacksonModule())
      .build();

  /// A record arm serializes with its `type` discriminator equal to the arm's simple name.
  @Test
  void serializesArmWithTypeDiscriminator() {
    var json = mapper.writeValueAsString((Decision) new Approve("alice", 100));
    assertThat(json).isEqualTo("{\"type\":\"Approve\",\"approver\":\"alice\",\"amount\":100}");
  }

  /// The `type` discriminator resolves deserialization to the matching arm.
  @Test
  void deserializesArmByDiscriminator() {
    var decision = mapper.readValue("{\"type\":\"Reject\",\"reason\":\"nope\"}", Decision.class);
    assertThat(decision).isInstanceOfSatisfying(Reject.class, r -> assertThat(r.reason()).isEqualTo("nope"));
  }

  /// A field-less arm still serializes as a valid object carrying only the discriminator.
  @Test
  void serializesEmptyArm() {
    var json = mapper.writeValueAsString((Decision) new Defer());
    assertThat(json).isEqualTo("{\"type\":\"Defer\"}");
  }

  /// A union nested inside another record carries the discriminator once, on the nested value.
  @Test
  void nestedUnionFieldCarriesDiscriminatorOnce() {
    var json = mapper.writeValueAsString(new Holder(new Approve("alice", 100)));
    assertThat(json).isEqualTo("{\"decision\":{\"type\":\"Approve\",\"approver\":\"alice\",\"amount\":100}}");
  }
}
