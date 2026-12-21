package pumpup.io.tasks;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import pumpup.core.hitl.RunJoinService;
import pumpup.core.hitl.RunLoopService;

/// Boot entrypoint — the loop map is in-memory only, so a restart respawns live runs' loops and finishes the waits
/// for runs that a stop left open.
@Component
@RequiredArgsConstructor
public class RunLoopBoot {

  private final RunLoopService runLoopService;
  private final RunJoinService runJoinService;

  /// After the context is ready (migrations done); principal-less, so the rescan is cross-tenant.
  @EventListener(ApplicationReadyEvent.class)
  public void onReady() {
    runLoopService.restartLoops();
    runJoinService.checkOpenJoins();
  }
}
