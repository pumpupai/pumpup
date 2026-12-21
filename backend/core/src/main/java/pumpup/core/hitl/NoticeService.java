package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.external.AppEvents;
import pumpup.external.AppEvents.NoticeRaised;

import static pumpup.common.Utils.abbreviate;

/// Decides which recorded HITL events notify the project's members, and raises each as a [NoticeRaised].
@Service
@RequiredArgsConstructor
public class NoticeService {

  /// Max chars of a notice `title` (feed, toast, Slack, email subject); `body` carries the full text.
  static final int TITLE_CHARS = 80;

  private final RunRepository runRepository;
  private final ApplicationEventPublisher publisher;

  /// Raises the notice for a freshly recorded HITL event, if it has one. After commit, so a rolled-back write
  /// notifies nobody.
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onHitlEventRecorded(AppEvents.HitlEventRecorded e) {
    var event = e.event();
    var run = runRepository.findByIdThrow(event.runId());
    mkNotice(event, run).ifPresent(publisher::publishEvent);
  }

  /// Maps a recorded HITL event to its notice — empty for the silent arms.
  static Optional<NoticeRaised> mkNotice(Event event, Run run) {
    var runName = run.name();
    var requestPath = "/projects/%s/inbox?session=%s".formatted(event.projectId(), event.runId());
    var runPath = "/projects/%s/agents/%s/runs/%s".formatted(event.projectId(), event.agentId(), event.runId());
    var notice = switch (event.payload()) {
      case Payload.ApprovalRequested p -> new NoticeRaised(NoticeRaised.Kind.APPROVAL, event, runName,
          mkTitle(p.summary()), p.summary(), requestPath);
      case Payload.ElicitationRequested p -> new NoticeRaised(NoticeRaised.Kind.ELICITATION, event, runName,
          mkTitle(p.summary()), p.summary(), requestPath);
      case Payload.ExceptionRaised p -> new NoticeRaised(NoticeRaised.Kind.EXCEPTION, event, runName,
          mkTitle(p.message()), p.message(), runPath);
      case Payload.Note p when p.notifyMembers() -> new NoticeRaised(NoticeRaised.Kind.NOTE, event, runName,
          mkTitle(p.message()), p.message(), runPath);
      // a stop for an unauthorized MCP connection: the admins get `org-events`, and the reconnect resumes the run
      case Payload.RunStopped _ when run.autoResume() -> null;
      // a halt (cancel / retry exhaustion) or a failure-step close is the exception signal
      case Payload.RunStopped p when p.status() != Run.Status.DONE || p.stepGroup() == StepGroup.FAILED -> {
        var reason = Objects.requireNonNullElse(p.reason(), "Run stopped");
        yield new NoticeRaised(NoticeRaised.Kind.EXCEPTION, event, runName, mkTitle(reason), reason, runPath);
      }
      // silent: run starts and clean closes, actions, decisions/answers (the queue is the record),
      // timeline-only notes
      default -> null;
    };
    return Optional.ofNullable(notice);
  }

  /// A notice's one-line `title`: the text's first line, minus any leading Markdown heading marks, cut to
  /// [#TITLE_CHARS].
  static String mkTitle(String text) {
    var line = text.strip().lines().findFirst().orElse("");
    var heading = line.replaceFirst("^#+\\s*", "");
    return abbreviate(heading, TITLE_CHARS);
  }
}
