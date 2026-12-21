package pumpup.core.live;

import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;

import com.pumpup.jrpc.api.RpcUnion;

/// A tenant-wide "this changed" pointer pushed to open tabs over `live.watch`; the FE maps each arm onto the
/// queries to invalidate. Ids only, bar [Toast] — the TanStack cache stays the single store.
@RpcUnion
public sealed interface Nudge {

  /// A run's state or timeline moved: any durable event, or a hard delete.
  record Run(ObjectId agentId, ObjectId runId) implements Nudge {
  }

  /// A project was created, edited or deleted.
  record Project(ObjectId projectId) implements Nudge {
  }

  /// A chat turn started on the project.
  record Assistant(ObjectId projectId) implements Nudge {
  }

  /// An agent was created, edited or deleted.
  record Agent(ObjectId agentId) implements Nudge {
  }

  /// An MCP connection went live.
  record McpConnections() implements Nudge {
  }

  /// A toast for the open tabs, the one arm that carries text; the SPA drops one for a project the user is not in.
  ///
  /// @param projectId the project it concerns; null for an org-wide toast
  /// @param path the SPA deep link a click opens
  record Toast(ToastKind kind, @Nullable ObjectId projectId, String title, String path) implements Nudge {
    /// What the toast is about — the SPA's prefix.
    public enum ToastKind {
      INPUT,
      EXCEPTION
    }
  }
}
