package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// Run-loop tuning (`app.run-loop`). Auto-bound via the `pumpup.infra.config` scan.
///
/// @param enabled Master switch — off under test so suites don't spawn background loops.
/// @param gateBlockTimeout How long a loop parks on its wake signal before exiting (the next event respawns it).
/// @param maxAttempts Agent-turn attempts before the run is stopped FAILED.
/// @param retryBackoff Sleep between failed turn attempts.
/// @param maxConcurrentTurns Model turns in flight across all loops; the rest park on the permit.
/// @param maxAgentTurns Consecutive agent turns with no HUMAN event; the loop halts the run ERROR at the budget.
/// @param maxChildDepth Levels of agent-started runs below a top-level run; a run at this level cannot start runs.
/// @param maxTenantTurns Runs of one tenant in a turn or in line for a turn permit; its other runs wait behind them.
@Validated
@ConfigurationProperties(prefix = "app.run-loop")
public record RunLoopProps(
    boolean enabled,
    @NotNull Duration gateBlockTimeout,
    @Positive int maxAttempts,
    @NotNull Duration retryBackoff,
    @Positive int maxConcurrentTurns,
    @Positive int maxAgentTurns,
    @Positive int maxChildDepth,
    @Positive int maxTenantTurns) {
}
