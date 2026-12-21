package pumpup.core.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import pumpup.domain.common.Types;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.external.AppEvents.NoticeRaised;
import pumpup.external.AppEvents.NoticeRaised.Kind;

import static org.assertj.core.api.Assertions.*;

/// Unit tests for [NoticeService#mkNotice] — which recorded events notify (a notifying table plus the silent arms),
/// and the notice title.
class NoticeServiceTest {

  private static final ObjectId PROJECT = new ObjectId("65a000000000000000000004");
  private static final ObjectId AGENT = new ObjectId("65a000000000000000000001");
  private static final ObjectId TASK = new ObjectId("65a000000000000000000002");
  private static final ObjectId EVENT = new ObjectId("65a000000000000000000003");
  private static final Run RUN = Run
      .create(PROJECT, AGENT, "Main", "IN_PROGRESS", RunData.empty(), new Origin.ManualOrigin())
      .withId(TASK);

  /// An as-recorded event (id assigned) carrying the given payload and source.
  private static Event recorded(Payload payload, Types.Actor source) {
    return Event.of(PROJECT, AGENT, TASK, source, Types.Actor.AGENT, payload).withId(EVENT);
  }

  /// Each notifying arm maps to its kind, title, body and deep link: the request's for a request, else the run's.
  @ParameterizedTest(name = "{0}")
  @MethodSource("mkNoticeCases")
  void aNotifyingEventRaisesItsNotice(String why, Event event, Kind kind, String title, String body, String path) {
    var notice = NoticeService.mkNotice(event, RUN).orElseThrow();

    assertThat(notice).isEqualTo(new NoticeRaised(kind, event, "Main", title, body, path));
  }

  /// One row per route: requests, an exception, a sent note, and the three exception closes (cancel, halt, failure
  /// step).
  static Stream<Arguments> mkNoticeCases() {
    var requestPath = "/projects/%s/inbox?session=%s".formatted(PROJECT, TASK);
    var runPath = "/projects/%s/agents/%s/runs/%s".formatted(PROJECT, AGENT, TASK);
    var cancelled = new Payload.RunStopped(Run.Status.CANCELLED, null, null, null);
    var haltReason = "Agent turn failed after 3 attempts: boom";
    var halted = new Payload.RunStopped(Run.Status.ERROR, null, null, haltReason);
    var failReason = "Run ended on failure step: Error";
    var failed = new Payload.RunStopped(Run.Status.DONE, "ab02", StepGroup.FAILED, failReason);
    var report = "# Weekly report\n\nPosted 15 alerts.";
    return Stream.of(
        Arguments.of("approval",
            recorded(new Payload.ApprovalRequested("Refund $240", Map.of(), List.of(), null), Types.Actor.AGENT),
            Kind.APPROVAL, "Refund $240", "Refund $240", requestPath),
        Arguments.of("elicitation",
            recorded(new Payload.ElicitationRequested("Need incident date", Map.of(), List.of(), List.of(),
                List.of()), Types.Actor.AGENT),
            Kind.ELICITATION, "Need incident date", "Need incident date", requestPath),
        Arguments.of("exception",
            recorded(new Payload.ExceptionRaised("boom", new Document()), Types.Actor.AGENT),
            Kind.EXCEPTION, "boom", "boom", runPath),
        Arguments.of("sent note, the first line as title",
            recorded(new Payload.Note(report, true), Types.Actor.AGENT),
            Kind.NOTE, "Weekly report", report, runPath),
        Arguments.of("user's cancel → exception",
            recorded(cancelled, Types.Actor.HUMAN), Kind.EXCEPTION, "Run stopped", "Run stopped", runPath),
        Arguments.of("halted close → exception, the stop reason as title and body",
            recorded(halted, Types.Actor.PLATFORM), Kind.EXCEPTION, haltReason, haltReason, runPath),
        Arguments.of("failure-step close → exception, the stop reason as title and body",
            recorded(failed, Types.Actor.PLATFORM), Kind.EXCEPTION, failReason, failReason, runPath));
  }

  /// A title is the text's first line without its heading marks, cut to [NoticeService#TITLE_CHARS] with `…`.
  @Test
  void aTitleIsTheFirstLineCut() {
    var longText = "x".repeat(NoticeService.TITLE_CHARS + 10);

    assertThat(NoticeService.mkTitle("\n  ## Daily roundup\nbody")).isEqualTo("Daily roundup");
    assertThat(NoticeService.mkTitle(longText)).hasSize(NoticeService.TITLE_CHARS + 1).endsWith("…");
  }

  /// Run starts, clean closes, actions by anyone, response events (decisions, provided answers), timeline-only
  /// notes, timeouts and assignments never notify.
  @Test
  void lifecycleActivityAndBookkeepingArmsAreSilent() {
    var action = new Payload.Action("Filed the claim", new Document(), WorkingPatch.empty(), OutputPatch.empty(),
        List.of());
    var silent = List.<Payload> of(
        new Payload.RunCreated("IN_PROGRESS", "Main", RunData.empty()),
        new Payload.RunStopped(Run.Status.DONE, "ab01", StepGroup.COMPLETE, null),
        action,
        new Payload.ApprovalDecided(new Outcome(OutcomeType.APPROVE, null, null), null, null),
        new Payload.ElicitationProvided(Map.of(), new ObjectId(), List.of()),
        new Payload.Note("fyi", false),
        new Payload.Timeout("IN_PROGRESS"),
        new Payload.Assignment(new ObjectId()));

    for (var source : List.of(Types.Actor.AGENT, Types.Actor.HUMAN, Types.Actor.PLATFORM)) {
      silent.forEach(p -> assertThat(NoticeService.mkNotice(recorded(p, source), RUN))
          .as("payload %s from %s must not notify", p.type(), source)
          .isEmpty());
    }
  }

  /// A stop for an unauthorized MCP connection raises no exception notice: the admins hear through `org-events`.
  @Test
  void aStopForAnUnauthorizedConnectionIsSilent() {
    var stopped = new Payload.RunStopped(Run.Status.CANCELLED, null, null, "Waiting for an admin to reconnect gmail");
    var flagged = RUN.withStatus(Run.Status.CANCELLED).withAutoResume(true);

    assertThat(NoticeService.mkNotice(recorded(stopped, Types.Actor.PLATFORM), flagged)).isEmpty();
  }
}
