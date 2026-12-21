package pumpup.domain.project;

import module java.base;
import lombok.With;
import org.jspecify.annotations.Nullable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.google.common.graph.GraphBuilder;
import com.google.common.graph.Graphs;
import org.bson.types.ObjectId;
import org.springframework.scheduling.support.CronExpression;

import pumpup.common.Utils;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.Types;

/// The [Agent] step value types — its step graph, embedded on the entity as pure data. They
/// travel on the SPA RPC wire and in the assistant tools directly, no DTO mirror; Spring Data persists them by
/// field name.
public final class ProjectTypes {
  private ProjectTypes() {
  }

  /// The shape of a minted step id — 4 lowercase hex chars. Client-mintable, so it's enforced.
  public static final String STEP_ID_PATTERN = "[0-9a-f]{4}";

  /// An agent's ordered steps (Kanban columns) as an adjacency list — each step lists the steps
  /// reachable from it. Ids are opaque and immutable; labels are freely editable.
  ///
  /// @param initialStepId Id of the step a run enters on creation.
  /// @param steps Declared steps in flow order; index = Kanban position.
  public record Steps(
      @NotNull @Pattern(regexp = STEP_ID_PATTERN) String initialStepId,
      @NotNull List<@Valid Step> steps) {

    /// The whole-graph invariants, as one cross-field check — fires at the IO boundary and again on
    /// every Mongo write (`ValidatingEntityCallback`). [#mkProblems] says which rule broke.
    @JsonIgnore
    @AssertTrue(message = "invalid step graph")
    public boolean isGraphValid() {
      return mkProblems().isEmpty();
    }

    /// "Ready" (initial) → "In Progress" → "Complete" | "Error" (both terminal). Agent-owned — a fresh
    /// agent is a hosted agent firing blind until its author writes a real graph.
    public static Steps mkDefault() {
      var ids = mkStepIds(4);
      var ready = ids.get(0);
      var inProgress = ids.get(1);
      var complete = ids.get(2);
      var error = ids.get(3);
      return new Steps(ready, List.of(
          new Step(ready, "Ready", Types.Actor.AGENT, StepGroup.READY, new LinkedHashSet<>(List.of(inProgress)), "",
              List.of()),
          new Step(inProgress, "In Progress", Types.Actor.AGENT, StepGroup.IN_PROGRESS,
              new LinkedHashSet<>(List.of(complete, error)), "", List.of()),
          new Step(complete, "Complete", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(), "", List.of()),
          new Step(error, "Error", Types.Actor.AGENT, StepGroup.FAILED, new LinkedHashSet<>(), "", List.of())));
    }

    /// `n` distinct ids for a graph built from scratch, where there is nothing yet to check against.
    public static List<String> mkStepIds(int n) {
      return Stream.generate(Steps::mk4Hex).distinct().limit(n).toList();
    }

    /// An id no step in this graph uses — the agent is the uniqueness scope, so the graph mints its own.
    public String mkStepId() {
      var taken = stepIds();
      return Stream.generate(Steps::mk4Hex).filter(id -> !taken.contains(id)).findFirst().orElseThrow();
    }

    /// A random 4-char hex id — opaque by design: labels are editable, so an id derived from one goes
    /// stale and then misleads the model, the audit log and anyone reading Mongo.
    private static String mk4Hex() {
      return "%04x".formatted(Utils.random.nextInt(0x10000));
    }

    /// The single id→[Step] resolution; callers hold the result and use its accessors / [Step#allows]
    /// / [Step#terminal] instead of re-scanning. Throws if undeclared — unreachable on a valid graph.
    public Step stepOf(String stepId) {
      return findStepById(stepId).orElseThrow(() -> new IllegalStateException("Undeclared step: " + stepId));
    }

    /// The tolerant variant, for the callers that ask about an id this graph may legitimately not
    /// declare: testing a live run against a replacement graph, and resolving a remap target.
    public Optional<Step> findStepById(String stepId) {
      return steps.stream().filter(s -> s.id().equals(stepId)).findFirst();
    }

    /// The first step carrying `label`. Labels aren't unique by contract, so this serves seeds, fixtures
    /// and human-entered references — runtime resolution goes through [#stepOf].
    public Optional<Step> findStepByLabel(String label) {
      return steps.stream().filter(s -> s.label().equals(label)).findFirst();
    }

    /// Every declared step id — the uniqueness scope for minting and the target set for validation.
    public Set<String> stepIds() {
      return steps.stream().map(Step::id).collect(Collectors.toSet());
    }

    /// Every broken structural invariant, empty when sound — the detail behind [#isGraphValid]'s
    /// pass/fail, for callers that want it (tests, the steps editor).
    public List<String> mkProblems() {
      if (steps.isEmpty())
        return List.of("An agent needs at least one step");

      var problems = new ArrayList<String>();
      var ids = stepIds();
      if (ids.size() != steps.size())
        problems.add("Step ids must be unique within an agent");
      if (!ids.contains(initialStepId))
        problems.add("Initial step is not declared: " + initialStepId);

      var unlabelled = steps.stream().filter(s -> s.label().isBlank()).map(Step::id).toList();
      if (!unlabelled.isEmpty())
        problems.add("Steps with a blank label: " + unlabelled);

      var dangling = steps.stream().flatMap(s -> s.exitIds().stream())
          .filter(to -> !ids.contains(to)).distinct().toList();
      if (!dangling.isEmpty())
        problems.add("Exits name undeclared steps: " + dangling);

      var misgrouped = steps.stream()
          .filter(s -> s.terminal() != switch (s.group()) {
            case COMPLETE, FAILED -> true;
            case READY, IN_PROGRESS -> false;
            case null -> false; // a null group is @NotNull's finding; a terminal step still doubles up here
          })
          .map(Step::id).toList();
      if (!misgrouped.isEmpty())
        problems
            .add("Terminal steps take group COMPLETE/FAILED and non-terminal ones READY/IN_PROGRESS: " + misgrouped);

      // human work is a gate the agent opens, not a lane of its own: a HUMAN-owned step never gets a turn
      // will change when we add HUMAN owned steps fully as a feature
      var notAgent = steps.stream().filter(s -> s.owner() != Types.Actor.AGENT).map(Step::id).toList();
      if (!notAgent.isEmpty())
        problems.add("Every step is agent-owned — humans act through gates, not steps: " + notAgent);

      // the walks resolve ids as they go, so they only run once the rules above say they all resolve
      if (problems.isEmpty()) {
        if (stepOf(initialStepId).terminal())
          problems.add("Initial step has no exits, so its runs could never move: " + initialStepId);
        else if (hasCycle())
          problems.add("Steps must not loop back: the graph has a cycle");
      }

      return problems;
    }

    /// Whether any transition path loops — the graph must be a DAG (Guava does the walk). Acyclic with
    /// every exit declared also guarantees a reachable terminal: each maximal path ends on an exitless step.
    private boolean hasCycle() {
      var graph = GraphBuilder.directed().allowsSelfLoops(true).<String> build();
      steps.forEach(s -> {
        graph.addNode(s.id());
        s.exitIds().forEach(exit -> graph.putEdge(s.id(), exit));
      });
      return Graphs.hasCycle(graph);
    }
  }

  /// The board grouping a step belongs to — Notion/Linear-style. A terminal step's group is the
  /// business outcome of the runs that close on it: COMPLETE (succeeded) or FAILED.
  public enum StepGroup {
    READY,
    IN_PROGRESS,
    COMPLETE,
    FAILED
  }

  /// One step in the flow — a Kanban column owned by an actor. Hold a resolved [Step] and call these
  /// directly rather than re-resolving by id. Entry criteria (gates on arriving here) land on the
  /// step when built — see `tech-docs/current/data-event-design.md`.
  ///
  /// @param id Opaque 4-char hex id, unique within the agent and immutable once minted.
  /// @param label Display name; freely editable, so never treat it as identity.
  /// @param owner The actor whose lane this step is.
  /// @param group Board grouping; must agree with terminality — COMPLETE/FAILED ⟺ terminal.
  /// @param exitIds Ids of the steps reachable from here; empty ⇒ terminal (rejects further transitions).
  /// @param instructions Markdown the agent reads while a run sits here; `""` when unset.
  /// @param checklist Advisory ordered checklist labels, compiled onto runs at creation (steps act as sections).
  public record Step(@Pattern(regexp = STEP_ID_PATTERN) String id, String label, Types.Actor owner,
      @NotNull StepGroup group,
      SequencedSet<@Pattern(regexp = STEP_ID_PATTERN) String> exitIds,
      String instructions,
      List<@NotBlank String> checklist) {
    /// True when the step has no outgoing edges — a terminal step.
    public boolean terminal() {
      return exitIds.isEmpty();
    }

    /// True iff the step of that id is reachable from this step in one move.
    public boolean allows(String toStepId) {
      return exitIds.contains(toStepId);
    }
  }

  /// The fields of a [Agent] that a project listing shows; a read projection, so Mongo returns only these.
  public record AgentSummary(ObjectId id, ObjectId projectId, String name, @Nullable Schedule schedule) {
  }

  /// An agent's recurrence. `nextFireAt` is the ticker's only durable state — the next slot to fire —
  /// and is derived by `AgentService.updateSchedule`, never supplied. A slot finer than the 5-minute
  /// tick collapses onto the tick.
  ///
  /// @param cron 5-field cron (minute hour day month weekday), read in `zone`.
  /// @param zone IANA zone id the cron is evaluated in.
  /// @param enabled Off keeps the config but never fires.
  /// @param data Input data every scheduled run starts with.
  /// @param text Input text every scheduled run starts with; `""` = none.
  /// @param nextFireAt Next slot to fire; null while disabled.
  @With
  public record Schedule(@NotBlank String cron, @NotBlank String zone, boolean enabled,
      @NotNull org.bson.Document data, @NotNull String text, @Nullable Instant nextFireAt) {
    public Schedule {
      // parse-fail here so a bad cron/zone is a validation error on every surface
      CronExpression.parse("0 " + cron);
      ZoneId.of(zone);
    }

    /// The first slot strictly after `now`, in the schedule's zone; a cron that never fires is bad input.
    public Instant next(Instant now) {
      var slot = CronExpression.parse("0 " + cron).next(now.atZone(ZoneId.of(zone)));
      if (slot == null)
        throw new ValidationException("cron never fires: " + cron);
      return slot.toInstant();
    }
  }

  /// A model-written description of a project or an agent, for the Playbook.
  ///
  /// @param text About 300 characters of plain English; `""` until first written.
  /// @param versionKey The agent's version it was written from, or for a project a hash of its version and its agents';
  ///        a different key now means it is stale.
  public record Summary(String text, int versionKey) {
    /// Not yet written, and stale: versions start at 1.
    public static final Summary NONE = new Summary("", 0);
  }
}
