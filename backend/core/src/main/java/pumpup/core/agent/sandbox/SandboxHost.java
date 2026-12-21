package pumpup.core.agent.sandbox;

import module java.base;

import org.bson.types.ObjectId;

/// The host-side lifecycle of a run's two dirs (workspace root and sandbox `/tmp`), behind which the Cloud
/// implementation does the root-only work (project quotas, deleting whatever the sandbox left). Both ops are idempotent.
public interface SandboxHost {

  /// Both dirs exist, owned by the JVM, and with the `docker` host capped under the run's own project quota.
  void prepareRun(ObjectId runId, Path root, Path scratch);

  /// Both dirs gone, whatever modes the sandbox set inside them.
  void removeRun(Path root, Path scratch);
}
