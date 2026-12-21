package pumpup.infra.ai;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.core.agent.RunAgentService;
import pumpup.domain.integration.McpConnection;

/// The model turns the agent and the assistant take, and the turn the current thread works in.
public final class Turns {

  /// The turn the current thread's model and tool calls belong to — bound by [RunAgentService.turn] and
  /// `AssistantService`.
  public static final ScopedValue<Turn> TURN = ScopedValue.newInstance();

  private Turns() {
  }

  /// One model turn: a run's agent turn or an assistant turn.
  public sealed interface Turn permits AgentTurn, ChatTurn {

    ObjectId tenantId();

    ObjectId projectId();

    /// The MCP connections whose tools the turn loaded.
    List<McpConnection> mcpConnections();

    /// The trace that groups one turn's calls.
    String traceId();
  }

  /// A run's agent turn.
  public record AgentTurn(ObjectId tenantId, ObjectId runId, ObjectId agentId, ObjectId projectId, String agent,
      String step, int turn, List<McpConnection> mcpConnections) implements Turn {

    @Override
    public String traceId() {
      return "%s-%d".formatted(runId, turn);
    }
  }

  /// An assistant turn, taken for the person who sent the message.
  ///
  /// @param userId The person who sent the message.
  /// @param project The project's name.
  public record ChatTurn(ObjectId tenantId, ObjectId userId, ObjectId projectId, String project, String traceId,
      List<McpConnection> mcpConnections) implements Turn {
  }
}
