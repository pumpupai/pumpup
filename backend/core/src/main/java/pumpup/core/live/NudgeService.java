package pumpup.core.live;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import pumpup.core.live.Nudge.Agent;
import pumpup.core.live.Nudge.Assistant;
import pumpup.core.live.Nudge.Project;
import pumpup.core.live.Nudge.Toast;
import pumpup.external.AppEvents;
import pumpup.external.AppEvents.AgentChanged;
import pumpup.external.AppEvents.AgentCreated;
import pumpup.external.AppEvents.AssistantChanged;
import pumpup.external.AppEvents.ProjectChanged;

/// In-process fan-out of [Nudge]s to open `live.watch` streams: one queue per stream, fed after
/// commit from [AppEvents]. Single JVM by design — no broker, no replay.
@Slf4j
@Service
public class NudgeService {

  /// One open stream — the procedure thread parked on `queue`, interrupted at shutdown.
  public record Subscriber(Thread thread, BlockingQueue<Nudge> queue) {
  }

  /// Open streams.
  private final Set<Subscriber> subscribers = ConcurrentHashMap.newKeySet();

  /// Register the calling thread as a stream; pair with [#unregister] in a `finally`.
  public Subscriber register() {
    var sub = new Subscriber(Thread.currentThread(), new LinkedBlockingQueue<>());
    subscribers.add(sub);
    return sub;
  }

  /// Drop a stream.
  public void unregister(Subscriber sub) {
    subscribers.remove(sub);
  }

  /// Open streams — the disconnect test's probe.
  public int countSubscribers() {
    return subscribers.size();
  }

  /// Queue the nudge on every open stream — O(streams), on the publisher's thread.
  private void push(Nudge nudge) {
    subscribers.forEach(sub -> sub.queue().add(nudge));
  }

  /// Context close (incl. DevTools restart): unpark every stream so graceful shutdown isn't held for the
  /// full phase timeout. `ContextClosedEvent` fires before the web server's graceful stop; `@PreDestroy` is after.
  @EventListener
  public void onContextClosed(ContextClosedEvent e) {
    subscribers.forEach(sub -> sub.thread().interrupt());
  }

  /* Cross Product event listeners *************************************************/
  /// Every durable event moves its run.
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onHitlEventRecorded(AppEvents.HitlEventRecorded e) {
    var event = e.event();
    push(new Nudge.Run(event.agentId(), event.runId()));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onProjectChanged(ProjectChanged e) {
    push(new Project(e.projectId()));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onAssistantChanged(AssistantChanged e) {
    push(new Assistant(e.projectId()));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onAgentCreated(AgentCreated e) {
    push(new Agent(e.agent().id()));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onAgentChanged(AgentChanged e) {
    push(new Agent(e.agentId()));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onRunDeleted(AppEvents.RunDeleted e) {
    push(new Nudge.Run(e.agentId(), e.runId()));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onMcpConnectionActivated(AppEvents.McpConnectionActivated e) {
    push(new Nudge.McpConnections());
  }

  /// A request or exception toasts on the open tabs; a note toasts from the notification feed.
  @EventListener
  public void onNoticeRaised(AppEvents.NoticeRaised n) {
    var kind = switch (n.kind()) {
      case APPROVAL, ELICITATION -> Toast.ToastKind.INPUT;
      case EXCEPTION -> Toast.ToastKind.EXCEPTION;
      case NOTE -> null;
    };
    if (kind != null) {
      var event = n.event();
      push(new Toast(kind, event.projectId(), n.title(), n.path()));
    }
  }
}
