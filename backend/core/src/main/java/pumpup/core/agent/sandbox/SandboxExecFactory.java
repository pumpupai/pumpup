package pumpup.core.agent.sandbox;

import module java.base;

import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.exec.ExecBackend;

import pumpup.infra.auth.PUPrincipal;

/// Builds the per-turn [ExecBackend] behind the agent's `Bash` tool.
@FunctionalInterface
public interface SandboxExecFactory {

  /// An [ExecBackend] bound to one run's workspace, scratch dir, owner principal and env.
  ExecBackend mkBackend(ObjectId runId, ObjectId agentId, ObjectId projectId, PUPrincipal owner,
      Path root, Path scratch, Map<String, String> env);
}
