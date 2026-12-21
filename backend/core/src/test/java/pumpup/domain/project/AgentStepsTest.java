package pumpup.domain.project;

import module java.base;

import org.junit.jupiter.api.Test;

import pumpup.domain.common.Types;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.project.ProjectTypes.Steps;

import static org.junit.jupiter.api.Assertions.*;

/// Unit test: `Steps`/`Step` graph invariants — the default graph, exit reachability, and every
/// `mkProblems` structural rule: uniqueness, initial declared, blank labels, exit resolution, cycles.
class AgentStepsTest {

  /// An agent-owned step with no instructions; the group derives from terminality so fixtures stay valid.
  private static Step step(String id, String label, String... exitIds) {
    var group = exitIds.length == 0 ? StepGroup.COMPLETE : StepGroup.IN_PROGRESS;
    return new Step(id, label, Types.Actor.AGENT, group, new LinkedHashSet<>(List.of(exitIds)), "", List.of());
  }

  /// The default graph is Ready → In Progress → Complete/Error, agent-owned, and structurally sound.
  @Test
  void theDefaultGraphIsOrderedAndAgentOwned() {
    var s = Steps.mkDefault();
    assertEquals(List.of("Ready", "In Progress", "Complete", "Error"),
        s.steps().stream().map(Step::label).toList());
    assertEquals(s.steps().getFirst().id(), s.initialStepId(), "runs start on the first column");
    assertTrue(s.steps().stream().allMatch(x -> x.owner() == Types.Actor.AGENT));
    assertEquals(List.of(StepGroup.READY, StepGroup.IN_PROGRESS, StepGroup.COMPLETE, StepGroup.FAILED),
        s.steps().stream().map(Step::group).toList(), "Error closes runs as failures, Complete as done");
    assertEquals(List.of(), s.mkProblems(), "the graph every agent starts on is sound");
  }

  /// Minted step ids are 4-char lowercase hex, and a batch mint never repeats one.
  @Test
  void mintedStepIdsAreOpaqueHexAndDistinct() {
    var ids = Steps.mkStepIds(200);
    assertEquals(200, Set.copyOf(ids).size(), "a batch mint never repeats");
    assertTrue(ids.stream().allMatch(id -> id.matches("[0-9a-f]{4}")), "4-char lowercase hex");
  }

  /// A step allows only its declared exits — not itself, and not a step reachable only transitively.
  @Test
  void aStepReachesOnlyItsDeclaredExits() {
    var s = Steps.mkDefault();
    var inProgress = s.findStepByLabel("In Progress").orElseThrow();
    var complete = s.findStepByLabel("Complete").orElseThrow();
    assertTrue(inProgress.allows(complete.id()));
    assertFalse(inProgress.allows(inProgress.id()), "a step doesn't reach itself");
    assertFalse(s.stepOf(s.initialStepId()).allows(complete.id()), "Ready reaches Complete only via In Progress");
    assertTrue(complete.terminal(), "no exits ⇒ terminal");
  }

  /// Each structural rule — step count, unique ids, declared initial, non-blank labels, resolved
  /// exits — is reported as its own, independent problem.
  @Test
  void structurallyBrokenGraphsAreReportedRuleByRule() {
    assertEquals(List.of("An agent needs at least one step"), new Steps("a", List.of()).mkProblems());

    assertProblem(new Steps("a", List.of(step("a", "A", "b"), step("b", "B"), step("b", "Dup"))),
        "Step ids must be unique");
    assertProblem(new Steps("zz", List.of(step("a", "A"))), "Initial step is not declared");
    assertProblem(new Steps("a", List.of(step("a", "  "))), "blank label");
    assertProblem(new Steps("a", List.of(step("a", "A", "ghost"))), "Exits name undeclared steps");
  }

  /// Assert the graph reports exactly one problem, matched on a distinctive fragment of its message.
  private static void assertProblem(Steps steps, String fragment) {
    var problems = steps.mkProblems();
    assertEquals(1, problems.size(), () -> "expected one problem, got " + problems);
    assertTrue(problems.getFirst().contains(fragment), () -> problems.getFirst());
  }

  /// A step's group must match its terminality — a terminal step needs COMPLETE/FAILED, and an
  /// exitless requirement holds in reverse too.
  @Test
  void aStepGroupMustMatchItsTerminality() {
    var terminalReady = new Steps("a", List.of(step("a", "A", "b"),
        new Step("b", "B", Types.Actor.AGENT, StepGroup.READY, new LinkedHashSet<>(), "", List.of())));
    assertProblem(terminalReady, "COMPLETE/FAILED");

    var openComplete = new Steps("a", List.of(
        new Step("a", "A", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(List.of("b")), "", List.of()),
        step("b", "B")));
    assertProblem(openComplete, "COMPLETE/FAILED");
  }

  /// Every step is agent-owned: a HUMAN lane is refused at the write, since the loop never turns there.
  @Test
  void aNonAgentOwnedStepIsReported() {
    var humanLane = new Steps("a", List.of(step("a", "A", "b"),
        new Step("b", "B", Types.Actor.HUMAN, StepGroup.IN_PROGRESS, new LinkedHashSet<>(List.of("c")), "", List.of()),
        step("c", "C")));
    assertProblem(humanLane, "agent-owned");
  }

  /// A cycle in the graph, including a single self-loop, is reported as a structural problem.
  @Test
  void aCyclicGraphIsReported() {
    var cycle = new Steps("a", List.of(step("a", "A", "b"), step("b", "B", "a"), step("c", "C")));
    assertProblem(cycle, "cycle");

    var selfLoop = new Steps("a", List.of(step("a", "A", "a", "b"), step("b", "B")));
    assertProblem(selfLoop, "cycle");
  }

  /// An initial step with no exits is reported — it would leave every run it starts stuck forever.
  @Test
  void aTerminalInitialStepIsReported() {
    var stuck = new Steps("a", List.of(step("a", "A")));
    assertProblem(stuck, "Initial step has no exits");
  }

  /// A step unreachable from the initial one is not a structural problem — dead weight, not a footgun.
  @Test
  void unreachableStepsAreAllowed() {
    var orphan = new Steps("a", List.of(step("a", "A", "b"), step("b", "B"), step("c", "C")));
    assertEquals(List.of(), orphan.mkProblems(), "unreachable steps are dead weight, not a footgun");
  }
}
