package pumpup.core.integration;

import module java.base;

import org.springframework.core.NestedExceptionUtils;

import pumpup.common.types.Wrappers.Pair;
import pumpup.domain.integration.McpConnection;

/// The exceptions of a turn's bound MCP connections.
public final class McpExceptions {

  private McpExceptions() {
  }

  /// A turn's bound MCP connections that need an admin to authorize them: not `ACTIVE`, or refused authorization
  /// now.
  @SuppressWarnings("serial")
  public static class ConnectionsUnauthorizedException extends RuntimeException {

    private final transient List<McpConnection> connections;

    public ConnectionsUnauthorizedException(List<McpConnection> connections) {
      super("MCP connections need an admin: " + connections.stream().map(McpConnection::label).toList());
      this.connections = List.copyOf(connections);
    }

    public List<McpConnection> connections() {
      return connections;
    }
  }

  /// A turn's bound MCP connections whose tools failed to load for a reason other than auth: the provider is down,
  /// or refuses our requests.
  @SuppressWarnings("serial")
  public static class ConnectionsFailedException extends RuntimeException {

    private final transient List<McpConnection> connections;

    /// The message names each connection with its root cause; the first failure is the cause.
    public ConnectionsFailedException(List<Pair<McpConnection, Throwable>> failures) {
      super("MCP connections failed to load: %s".formatted(failures.stream()
          .map(f -> "%s %s: %s".formatted(f.first().label(), f.first().id(),
              NestedExceptionUtils.getMostSpecificCause(f.second())))
          .toList()), failures.getFirst().second());
      this.connections = failures.stream().map(Pair::first).toList();
    }

    public List<McpConnection> connections() {
      return connections;
    }
  }
}
