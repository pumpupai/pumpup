package pumpup.infra.config;

import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.ai.util.JacksonUtils;
import tools.jackson.databind.DatabindException;

import com.pumpup.jrpc.api.RpcUnion;

import static org.junit.jupiter.api.Assertions.*;

/// Verifies Spring AI's private mapper discovers Pumpup's shared Jackson modules.
class McpJacksonModuleTest {

  /// Spring AI builds its own mapper, so every ServiceLoader-registered module must still reach it:
  /// scalar ObjectId, the RPC union discriminator, and the non-null record guard.
  @Test
  void springAiMapperDiscoversTheSharedJacksonModules() {
    var mapper = JacksonUtils.getDefaultJsonMapper();
    var id = new ObjectId("665f1a2b3c4d5e6f7a8b9c0d");

    assertEquals("\"665f1a2b3c4d5e6f7a8b9c0d\"", mapper.writeValueAsString(id));
    assertEquals(id, mapper.readValue("\"665f1a2b3c4d5e6f7a8b9c0d\"", ObjectId.class));
    assertEquals("{\"type\":\"Text\",\"value\":\"kept\"}",
        mapper.writeValueAsString(new UnionResult.Text("kept")));

    var rejected = assertThrows(DatabindException.class,
        () -> mapper.readValue("{\"required\":null,\"optional\":null}", NullableResult.class));
    assertTrue(rejected.getMessage().contains("required"),
        "the rejection must name the offending component, got: " + rejected.getMessage());
  }

  /// Representative structured result containing a nullable component.
  private record NullableResult(String required, @Nullable String optional) {
  }

  /// Representative sealed result using the shared RPC wire convention.
  @RpcUnion
  private sealed interface UnionResult {
    /// One representative union arm.
    record Text(String value) implements UnionResult {
    }
  }
}
