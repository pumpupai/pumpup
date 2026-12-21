package pumpup.io.rpc.dto;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;

import pumpup.core.integration.McpProviders.McpProvider;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;

/// DTOs for the `mcpConnections.*` procedures — the settings list, the listed providers and the consent-starting
/// mutations.
public final class McpConnectionDto {
  private McpConnectionDto() {
  }

  /// One connection for the settings list; `provider` is the [McpProvider] key it was made from (null for a
  /// custom URL), `connectedByName` the resolved display name, `oauth` false for a header or no-auth connection.
  public record McpConnectionRow(ObjectId id, String label, @Nullable String provider, String mcpUrl,
      ConnectionStatus status,
      ObjectId connectedBy, @Nullable String connectedByName, Instant updatedAt, boolean oauth) {
  }

  /// Output of `mcpConnections.list`.
  public record McpConnectionListResult(List<McpConnectionRow> items) {
  }

  /// Output of `mcpConnections.providers`.
  public record McpProviderListResult(List<McpProvider> items) {
  }

  /// Input for `mcpConnections.connectStart`: the [McpProvider] key the URL came from (null for a custom URL) and
  /// the MCP server URL.
  public record McpConnectStartInput(@Nullable String provider, @NotBlank String mcpUrl) {
  }

  /// Output of `mcpConnections.connectStart`: the new `PENDING` connection and the provider's consent URL.
  public record McpConnectStartResult(ObjectId id, String url) {
  }

  /// Input for `mcpConnections.connectWithHeader`: as [McpConnectStartInput], plus the header to send.
  public record McpConnectHeaderInput(@Nullable String provider, @NotBlank String mcpUrl,
      @NotNull @Valid StaticHeader header) {
  }

  /// Input for `mcpConnections.replaceHeader`: the header connection and its new header.
  public record McpReplaceHeaderInput(ObjectId id, @NotNull @Valid StaticHeader header) {
  }
}
