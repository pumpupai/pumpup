package pumpup.core.ai.prompts;

import module java.base;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import gg.jte.TemplateOutput;
import gg.jte.generated.precompiled.Templates;
import org.springframework.data.projection.ProjectionFactory;
import org.springframework.stereotype.Service;

import pumpup.common.types.JTERenderable;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event;
import pumpup.domain.run.Run;

/// Prompt-building support: exposes precompiled JTE [Templates], projects entities for template data, and
/// renders one-line event summaries for prompt context.
@Slf4j
@RequiredArgsConstructor
@Service
public class PromptService {
  private final ProjectionFactory projectionFactory;
  @Getter
  private final Templates templates;

  /// Project each entity onto `clazz`'s Spring Data REST projection interface for template rendering.
  public <T, R> List<T> convertToProjection(List<R> entities, Class<T> clazz) {

    var res = entities.stream()
        .map(entity ->
        //conversionService.convert(entity, clazz))
        projectionFactory.createProjection(clazz, entity))
        .collect(Collectors.toList());

    return res;
  }

  /// One-line payload summary for an event line, in the prompt and in the agent's `listRunEvents`.
  public static String mkPayloadSummary(Event.Payload payload) {
    return switch (payload) {
      case Event.Payload.ApprovalRequested p -> "approval requested: " + p.summary();
      case Event.Payload.ApprovalDecided p -> "decided %s%s%s".formatted(p.outcome().type(),
          p.outcome().reasonCode() == null ? "" : " (%s)".formatted(p.outcome().reasonCode()),
          p.outcome().note() == null ? "" : " — " + p.outcome().note());
      case Event.Payload.ElicitationRequested p -> "information requested: " + p.summary();
      case Event.Payload.ElicitationProvided p -> "answers: " + p.answers();
      case Event.Payload.ElicitationDeclined p -> "information request declined%s".formatted(
          p.note() == null ? "" : " — " + p.note());
      case Event.Payload.Action p -> {
        var working = mkPatchSummary("working data", p.working().data());
        var output = mkPatchSummary("output data", p.output().data());
        var text = p.output().text() == null ? "" : " (output text replaced)";
        yield "%s%s%s%s".formatted(p.description(), working, output, text);
      }
      case Event.Payload.ExceptionRaised p -> "exception: " + p.message();
      case Event.Payload.Note p -> p.notifyMembers() ? "note sent to members: %s".formatted(p.message()) : p.message();
      case Event.Payload.RunsStarted p -> {
        var wait = switch (p.joinStrategy()) {
          case null -> "";
          case Run.JoinStrategy s -> " and waits (%s)".formatted(s);
        };
        yield "started %d runs of %s%s".formatted(p.runIds().size(), p.agentName(), wait);
      }
      case Event.Payload.ResultsPublished p -> {
        var names = p.files().stream().map(Types.Attachment::label).collect(Collectors.joining(", "));
        yield "published %d results: %s".formatted(p.files().size(), names);
      }
      // a count only: this line goes to analytics too, and the turn prompt renders each result
      case Event.Payload.RunsJoined p -> {
        var succeeded = p.results().stream()
            .filter(r -> r.status() == Run.Status.DONE && r.group() != StepGroup.FAILED).count();
        yield "the wait (%s) ended: %d runs, %d succeeded, %d failed".formatted(p.strategy(), p.results().size(),
            succeeded, p.results().size() - succeeded);
      }
      case Event.Payload.Timeout p -> "SLA timeout in step " + p.stepId();
      case Event.Payload.Assignment p -> "assigned to " + p.assigneeId();
      case Event.Payload.RunCreated p -> {
        // the turn snapshot carries the input itself; this line says only which parts the run was given
        var input = p.input();
        var parts = Stream.of(
            input.text().isBlank() ? null : "text",
            input.data().isEmpty() ? null : "data %s".formatted(input.data().keySet()),
            input.files().isEmpty() ? null : "%d files".formatted(input.files().size()))
            .filter(Objects::nonNull).toList();
        yield parts.isEmpty() ? "run created: " + p.name()
            : "run created: %s (input: %s)".formatted(p.name(), String.join(", ", parts));
      }
      case Event.Payload.RunStopped p -> "run stopped %s%s".formatted(p.status(),
          p.reason() == null ? "" : " — " + p.reason());
    };
  }

  /// ` (<area> set [keys], unset [keys])` for a data patch that changes something, else `""`.
  private static String mkPatchSummary(String area, MetadataPatch patch) {
    return patch.isEmpty() ? "" : " (%s set %s, unset %s)".formatted(area, patch.set().keySet(), patch.unset());
  }

  /// Wraps a literal string as a [JTERenderable] for templates that expect a renderable value.
  public record JTEString(String content) implements JTERenderable {
    @Override
    public void writeTo(TemplateOutput output) {
      output.writeContent(content);
    }
  }

}
