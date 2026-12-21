package pumpup.io.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.domain.data.Table;
import pumpup.domain.data.TableService;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.sandbox.SandboxPrincipal;

/// What a sandbox call may reach: the run, agent and project of the `Bash` call whose token it carries.
@Component
@RequiredArgsConstructor
class SandboxAccess {

  private final TableService tableService;
  private final RunRepository runRepository;
  private final AgentRepository agentRepository;

  /// The calling container's grant.
  SandboxPrincipal getPrincipal() {
    return (SandboxPrincipal) AuthUtils.getPrincipal();
  }

  /// The grant's project's table named `name`; any other project's table 404s.
  Table findTable(String name) {
    return tableService.findTable(getPrincipal().projectId(), name);
  }

  /// The grant's run, refused when it is parked: a gate is open, or it waits for runs.
  Run findWritableRun() {
    var run = runRepository.findByIdThrow(getPrincipal().runId());
    // the tool's in-turn parked flag is out of reach here, so read what parking wrote on the run
    if (run.status() == Run.Status.WAITING || run.waitsForRuns())
      throw new ConflictException("the run is parked (a gate is open, or it waits for runs) — no further writes");
    return run;
  }

  /// The grant's agent.
  Agent findAgent() {
    return agentRepository.findByIdThrow(getPrincipal().agentId());
  }
}
