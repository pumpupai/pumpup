package pumpup.core.hitl;

import module java.base;
import org.jspecify.annotations.Nullable;

import pumpup.domain.project.Agent;
import pumpup.domain.run.Run;
import pumpup.infra.ai.FailedFinishAdvisor.FailedReply;

/// The [RunLoopService] loop body — one bounded agent turn against the freshly-loaded run and live
/// agent definition, recording all work through ingest. Single consumer by design.
public interface RunAgent {

  /// Take one turn; returns its result once the agent can't proceed without new input. Anything thrown is retried
  /// by the loop up to `app.run-loop.max-attempts`; `retry` is null on the first attempt.
  TurnResult turn(Agent agent, Run run, @Nullable Retry retry) throws Exception;

  /// One turn's outcome.
  ///
  /// @param status the agent's closing plain-text status, blank when it said nothing
  /// @param limitHit the turn hit a tool-call limit, so it always gets a next turn
  record TurnResult(String status, boolean limitHit) {
  }

  /// A repeat of a turn after a failed attempt, for the turn message to tell the model about.
  ///
  /// @param attempt this attempt's number, from 2
  /// @param failure the last attempt's failed reply; null when it failed another way
  record Retry(int attempt, @Nullable FailedReply failure) {
  }
}
