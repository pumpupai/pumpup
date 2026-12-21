# Run orchestration — the agent loop

How a run is driven: the loop around the hosted agent (`hosted-agent.md`). Code: `pumpup.core.hitl.RunLoopService` and `RunAgent`.

## Design

One JVM on one VM, scaled vertically. An in-process map of run id to loop is the only mutual exclusion. Mongo is there for restart durability, and the event log is the signal bus. There is no lease, no execution document, no worker pool and no polling.

## One virtual thread per live run

Each iteration the loop reloads the run and the agent definition (so an edit is picked up between turns, never inside one), takes one `RunAgent.turn` when the run is RUNNING on an agent-owned step and waits for no runs, then parks until an event arrives or the park times out.

- **Wake** — every recorded event publishes `HitlEventRecorded`. The listener wakes the run's loop, or starts one when there is none. After a turn the loop keeps exactly one wake permit, so a turn that recorded anything gets one more look, however many events it recorded.
- **Stall** — a turn that recorded nothing would never be woken, so the loop halts the run as ERROR with the agent's closing text as the reason. A turn that hit a tool-call limit is not a stall.
- **Turn budget** — the loop counts consecutive agent turns; any HUMAN event or `runs_joined` resets the count. At `max-agent-turns` (20) the loop halts the run as ERROR. The check is where the next agent turn would start, so a turn that hands the run to a human is never the one halted.
- **Create is start** — `run_created` is a wake signal like any other. Nothing calls a start method, and there is no create-without-execute. Resume is the same: its HUMAN note starts a new loop.
- **Park timeout is exit** (`gate-block-timeout`, 1 hour). The next event starts a new loop, the same path as restart recovery.
- **Boot rescan** (`io.tasks.RunLoopBoot`) — finds RUNNING runs on agent-owned steps across all tenants and starts their loops. Runs that wait on a human or for runs need no thread. Then `RunJoinService.checkOpenJoins` checks each open wait for runs, below. Each loop thread runs under its tenant's org system token.
- **Retry** — a `RetryTemplate` around each turn (3 attempts, fixed backoff). An interrupt is cancellation and is never retried; nor is `ConnectionsUnauthorizedException`, which stops the run for an admin instead (System stop, below). After the last attempt the loop calls `stopRun(ERROR, reason)` with a plain reason ("The agent hit an error and stopped after 3 tries…", or one naming the connections when `ConnectionsFailedException` caused it); the raw cause goes to the log and to `errors:turn_attempts_exhausted` (`cause` and the deepest `root_cause`).
- **Concurrency** — one semaphore across all loops (`max-concurrent-turns`, 32), held only while a turn is in flight. Sandbox containers have their own, smaller permit (`hosted-agent.md`).
- **Tenant line** — a fair semaphore per tenant (`max-tenant-turns`, 64), taken before the shared one and held for the same turn. It covers every run of the tenant, not only agent-started ones. Runs over it wait in order; they keep status RUNNING, and a parked run holds nothing. The semaphores are in memory and start empty at boot.
- **Shutdown** — interrupts every loop; the next boot's rescan starts them again.
- **Delete** — a run delete (alone, or cascaded from its agent or project) interrupts the run's loop after commit, so a turn in flight does not retry on a run that is gone.

## The `RunAgent` boundary

One functional interface, `turn(agent, run)`, with one bean: `RunAgentService`. The loop hands over a fresh snapshot each turn. The transcript and the last event seen are the agent's own concern.

## Run lifecycle

Status is `RUNNING | WAITING | DONE | CANCELLED | ERROR`. The last three are finished states (`Run.finished()`). CANCELLED and ERROR carry a `stopReason` and can resume; DONE cannot.

Lifecycle and gate operations are direct operations in `RunService` that record an event as their output. They are not events that a caller ingests.

- **`stopRun(outcome, reason)`** — the one halt path, behind cancel and behind retry exhaustion. It records `run_stopped` and does nothing on a finished run. `waitingSince` survives the halt, so a resume can restore a gate that was open.
- **Terminal step** — entering one records `run_stopped(DONE)` in the same transaction, so that write records two events.
- **System stop** — `stopRun(CANCELLED, reason, autoResume=true)` (`EventIngestService.stopForConnection`) when a bound MCP connection is unauthorized: when the turn throws `ConnectionsUnauthorizedException`, which the retry excludes. `Run.autoResume` marks the run for the reconnect's auto-resume (`mcp-client.md`); the turn's own check is the real gate, so an early resume just stops again. It sends no `agent-exceptions` notice.
- **`resumeRun`** — CANCELLED or ERROR back to RUNNING (or WAITING when a request is still open), from the current step; never a copy or a rewind. It clears `autoResume` and records a `note` with the optional reason (HUMAN from the SPA and the assistant, PLATFORM from auto-resume), which the agent reads on its next turn. A run halted on a terminal step cannot resume (409).
- **`openRequest` / `answerRequest`** — the gate pair (`data-event-design.md`).
- **Cancel** — `stopRun(CANCELLED)` plus an interrupt of the loop. The interrupt only makes the stop prompt; the stop alone is correct. A run that waits for runs cancels the live ones with it, recursively, and so does deleting it; runs started without a wait go on.

## Waiting for runs

A `startRuns` call with a wait strategy (`triggers.md`) sets `Run.join` in the transaction that records `runs_started`. The run stays RUNNING, is not in the inbox, and takes no turn while `join` is set. Code: `RunJoinService`.

- **Check** — after commit, `runs_started` on the caller and `run_stopped` or a delete of one of its runs re-check the wait. The check is async: the cancels below must not join the committed transaction.
- **Close** — when the strategy is met: cancel the live rest ("the wait ended"), copy each run's output files, then one transaction records `runs_joined`, claims the copies and clears `join`. Cancel before close, so a JVM stop between them leaves the wait open for the boot check. The close matches on the `runs_started` event id, so a second check changes nothing.
- **Boot check** — re-checks every RUNNING run with an open wait, under its tenant's token. It recovers a stop between a run's commit and its listener, and between the cancels and the close.
- No time limit on a wait.

There is no cap on live runs, and no queued status: a run that waits for a turn is RUNNING. `app.plans.<plan>.max-live-runs` is still configured but not enforced: a webhook fan-out plus runs parked on gates hit it in prod, and credits already meter usage (removed 2026-09-28).

Notifications on run events: `notifications.md`. Config: `app.run-loop.*` (`RunLoopProps`); `enabled` is off under test.
