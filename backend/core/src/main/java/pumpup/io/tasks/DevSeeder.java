package pumpup.io.tasks;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.springframework.jmx.export.annotation.ManagedOperation;
import org.springframework.jmx.export.annotation.ManagedOperationParameter;
import org.springframework.jmx.export.annotation.ManagedOperationParameters;
import org.springframework.jmx.export.annotation.ManagedResource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import pumpup.common.Utils;
import pumpup.core.hitl.EventIngestService;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.common.Types;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.ApprovalRecommendation;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.FieldBid;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.infra.auth.AuthUtils;

/// Dev-fixture seeder, driven through an admin JMX MBean (`mise run //backend:seed`, or JConsole directly).
/// Pending-only: human decisions go through the RPC surface, so the FE "Done" tab stays empty.
@Slf4j
@Component
@RequiredArgsConstructor
@ManagedResource(objectName = "pumpup:type=Admin,name=Seeder")
public class DevSeeder {

  private final TenantStore tenantStore;
  private final UserRepository userRepository;
  private final ProjectRepository projectRepository;
  private final ProjectService projectService;
  private final AgentRepository agentRepository;
  private final AgentService agentService;
  private final RunService runService;
  private final EventIngestService eventIngestService;
  private final TransactionTemplate transactionTemplate;

  /// Seeds fixture agents into one tenant's "Demo" project, driving every fixture through the normal ingest path so
  /// seeded data is indistinguishable from real. An existing agent is skipped unless `force` re-creates it.
  @ManagedOperation(description = "Seed representative agents, runs and events into one local tenant")
  @ManagedOperationParameters({
      @ManagedOperationParameter(name = "tenantExtId", description = "External org id of the target tenant; blank when only one tenant exists"),
      @ManagedOperationParameter(name = "force", description = "Delete and re-create seed agents that already exist") })
  public String runSeed(String tenantExtId, boolean force) {
    var tenant = tenantStore.find()
        .orElseThrow(() -> new IllegalStateException("seed needs a tenant — sign into the SPA once"));
    // JMX threads carry no principal by default; set one explicitly here and clear it in finally.
    // The tenant's first user, so the Demo project gets a real owner
    var owner = userRepository.findAll().getFirst();
    var auth = AuthUtils.getAuthFromUser(owner, tenant);
    AuthUtils.setCurrentAuthExplicitly(auth);
    try {
      var project = projectRepository.findAll().stream().filter(a -> a.name().equals(DEMO_APP)).findFirst()
          .orElseGet(
              () -> projectService.createProject(DEMO_APP, Project.DEFAULT_ICON, "", new Document(), List.of()));
      var seeded = new ArrayList<String>();
      for (var seed : SEED) {
        var existing = agentRepository.findByProjectId(project.id()).stream()
            .filter(p -> p.name().equals(seed.displayName())).findFirst();
        if (force) {
          existing.ifPresent(p -> agentService.deleteAgent(p.id()));
        }
        seeded.add(existing.isEmpty() || force ? runSeedAgent(project, seed)
            : "%s (existing, skipped)".formatted(seed.displayName()));
      }
      log.info("seeded {}", seeded);
      return "seeded " + String.join(", ", seeded);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  /// Create the agent in the project and drive its runs; returns the summary line.
  private String runSeedAgent(Project project, SeedAgent seed) {
    var steps = Steps.mkDefault();
    var agent = agentService.createAgent(project.id(), seed.displayName(), seed.instructions(), steps,
        new Document(), List.of());
    // one transaction per run: the loop wakes after commit, so it sees the run with all its events (a gate parks it)
    for (var run : seed.runs())
      transactionTemplate.executeWithoutResult(_ -> runSeedRun(agent, run));
    return "%s (%d runs)".formatted(agent.name(), seed.runs().size());
  }

  /// Create the run, then ingest its events in authored order so any transitioning event lands last;
  /// requests route through the gate op.
  private void runSeedRun(Agent agent, SeedRun run) {
    var created = runService.createRun(agent, run.name(), run.input(), new Origin.ManualOrigin());
    for (var event : run.events()) {
      var target = Utils.mapIfNonNull(event.transitionsToLabel(),
          label -> agent.steps().findStepByLabel(label).orElseThrow().id());
      switch (event.payload()) {
        case Payload.ApprovalRequested _,Payload.ElicitationRequested _ ->
          eventIngestService.openRequest(agent, created.id(), event.payload());
        default -> eventIngestService.ingest(agent, created.id(), Types.Actor.AGENT, event.payload(), target);
      }
    }
  }

  // ---- fixtures -------------------------------------------------------------

  /// The project every seed agent is created in.
  private static final String DEMO_APP = "Demo";

  /// One seeded event: the domain payload plus an optional transition target, named by step *label*
  /// (resolved to the minted id at ingest — seeds can't know the ids).
  private record SeedEvent(Payload payload, @Nullable String transitionsToLabel) {
    /// Defaults `transitionsToLabel` to null — a non-transitioning event.
    SeedEvent(Payload payload) {
      this(payload, null);
    }
  }

  /// One seeded run and its ordered events.
  private record SeedRun(String name, RunData input, List<SeedEvent> events) {
    /// Defaults `input` to empty.
    SeedRun(String name, List<SeedEvent> events) {
      this(name, RunData.empty(), events);
    }
  }

  /// One agent's face, instructions + runs; `displayName` is the identifier `runSeed` skips on.
  private record SeedAgent(String displayName, String instructions, List<SeedRun> runs) {
  }

  /// Elicitation A (claims underwriting) — Text/TextArea/Number/Slider/Select/FileField (single).
  private static final List<Field> UNDERWRITING_FIELDS = List.of(
      new Field.Text("underwriter_email", "Underwriter email", null, true, null, null, Field.TextFormat.EMAIL),
      new Field.TextArea("assessment", "Assessment notes", null, false, null, 1000),
      new Field.Number("adjusted_amount", "Adjusted payout ($)", null, false, 0.0, 100000.0, true),
      new Field.Slider("risk_score", "Risk score", null, true, 0, 10, 0.5),
      new Field.Select("decision", "Recommendation", null, true,
          new LinkedHashSet<>(List.of("approve", "reject", "escalate"))),
      new Field.FileField("policy_doc", "Signed policy document", null, true, false));

  /// Elicitation B (incident triage) — Multiselect/DateField/Time/DateTime/Switch/FileField (multiple).
  private static final List<Field> INCIDENT_FIELDS = List.of(
      new Field.Multiselect("systems", "Affected systems", null, true,
          new LinkedHashSet<>(List.of("api", "db", "web", "queue"))),
      new Field.DateField("incident_date", "Incident date", null, true, LocalDate.of(2026, 1, 1), null),
      new Field.Time("detected_at", "Detected at (local time)", null, false, null, null),
      new Field.DateTime("first_alert", "First alert", null, false, LocalDateTime.of(2026, 1, 1, 0, 0), null),
      new Field.Switch("customer_impact", "Customer-facing impact?", null, true),
      new Field.FileField("evidence", "Screenshots / logs", null, false, true));

  /// The hosted-agent demo agents' prompts and run input, shared with the live tests so `test:live` runs the seeded
  /// text exactly.
  public static final String EXPENSE_APPROVAL_INSTRUCTIONS = """
      Process one expense reimbursement case.

      1. Read the expense from the run input (amount, vendor, submittedBy) and record that you validated it \
      against the reimbursement policy (auto-approve limit $2,500).
      2. Move the run to In Progress, then request approval from the team lead with the expense context and your \
      recommendation.
      3. On approve: record the payment as issued and move the run to Complete. On reject: note the reason and \
      move the run to Error.
      """;
  public static final Document EXPENSE_APPROVAL_INPUT = new Document("amount", "$1,800").append("vendor", "Shack15")
      .append("submittedBy", "jordan@acme.test");
  public static final String VENDOR_CHECK_INSTRUCTIONS = """
      Confirm one vendor's official website.

      1. Read the vendor name from the run input and search the web for its official site.
      2. Fetch the most likely official page to confirm it belongs to the vendor.
      3. Record the confirmed URL in working data as vendorSite and move the run to Complete.
      """;
  public static final Document VENDOR_CHECK_INPUT = new Document("vendor", "Shack15");
  public static final String DATA_CRUNCH_INSTRUCTIONS = """
      Produce a spend summary from one quarter's raw transactions.

      1. Read the raw CSV from the run input (transactionsCsv) and write it to transactions.csv in your \
      workspace.
      2. Use Bash with python to compute the total spend and the spend per category, and write the \
      per-category spend to spend-by-category.csv, then publish it with attachFiles (area OUTPUT).
      3. Publish a short summary with the total as the output text, record the totals in an action and move \
      the run to Complete.
      """;
  public static final Document DATA_CRUNCH_INPUT = new Document("transactionsCsv", """
      date,category,vendor,amount
      2026-07-03,software,Linear,84.00
      2026-07-11,travel,United,642.30
      2026-07-19,software,Vercel,220.00
      2026-08-02,meals,Souvla,58.75
      2026-08-09,travel,Lyft,23.40
      2026-08-15,software,OpenAI,400.00
      2026-08-27,meals,Tartine,31.20
      2026-09-04,travel,United,588.90
      2026-09-12,software,Notion,96.00
      2026-09-21,meals,Souvla,64.10
      """);

  /// Exercises every event and field arm: approvals with/without a recommendation, transitioning actions and
  /// exceptions, all 11 elicitation field types, and one bare run per hosted-agent demo agent for the live loop.
  private static final List<SeedAgent> SEED = List.of(
      new SeedAgent("Access Requests",
          """
              Triage one internal access request.

              1. Read the request from the run's events (requester, scope) and, if needed, from the run input.
              2. Move the run to In Progress and request approval from the resource owner with the request context \
              and your recommendation (read-only scopes are low risk; write or admin scopes need a justification).
              3. On approve: record the grant (requester, scope) and move the run to Complete. On reject: note the \
              reason and move the run to Error. If more information is requested, ask the requester for the \
              justification with requestElicitation, then request approval again.
              """,
          List.of(
              new SeedRun("Access Requests Queue", List.of(
                  new SeedEvent(new Payload.Note("Seed data — internal access request triage.", false)),
                  new SeedEvent(new Payload.Action("Synced upstream inbox", new Document("source", "seed"),
                      WorkingPatch.empty(), OutputPatch.empty(), List.of())),
                  new SeedEvent(new Payload.ApprovalRequested(
                      "Approve read access to the analytics dashboard for a new hire",
                      Map.of("Requester", "jordan@acme.test", "Scope", "analytics:read"), List.of(), null)))))),

      new SeedAgent("Claims Refund v1",
          """
              Process one insurance claim refund.

              1. Read the claim from the run's events and input (claim id, policy, amount, cause).
              2. If a decision or answers are already on the run, act on them: approved — record the payout as issued \
              and move the run to Complete; rejected — note the reason and move the run to Error; escalated or more \
              information requested — ask the underwriter for the missing input with requestElicitation, then \
              request approval again.
              3. Otherwise validate the claim against the policy limits (auto-approve up to $500; senior review \
              above), move the run to In Progress, and request approval with your recommendation.
              4. A claim that cannot be processed (missing or unreadable documents) is an exception; report it and \
              move the run to Error.
              """,
          List.of(
              new SeedRun("Refund Triage C-1029", List.of(
                  new SeedEvent(
                      new Payload.Note("Escalating ambiguous refunds to senior review per policy.", false)),
                  new SeedEvent(new Payload.ApprovalRequested(
                      "Approve claim payout of $240 for collision damage",
                      Map.of("Claim ID", "C-1029", "Policy", "POL-228193", "Recommended payout", "$240"), List.of(),
                      new ApprovalRecommendation(new Outcome(OutcomeType.APPROVE, null, null), 0.91,
                          "Damage pattern matches reported cause; estimate within policy limits."))))),
              new SeedRun("Appeal Case #42",
                  new RunData(new Document("claimId", "C-0042").append("openedBy", "agent"), List.of(), ""),
                  List.of(
                      new SeedEvent(new Payload.Action("Picked up the appeal for processing", new Document(),
                          WorkingPatch.empty(), OutputPatch.empty(), List.of()), "In Progress"),
                      new SeedEvent(new Payload.Action(
                          "Generated payment order for adjusted amount and closed the case",
                          new Document("orderId", "ORD-9823").append("amount", "$1,200"),
                          new WorkingPatch(
                              new MetadataPatch(
                                  new Document("resolution", "edit_and_approve").append("paidAmount", 1200),
                                  new Document(), List.of()),
                              List.of()),
                          OutputPatch.empty(), List.of()), "Complete"))),
              new SeedRun("High-Value Review C-3001", List.of(
                  new SeedEvent(new Payload.Action("Started document intake and OCR", new Document(),
                      WorkingPatch.empty(), OutputPatch.empty(), List.of()), "In Progress"),
                  new SeedEvent(new Payload.ExceptionRaised(
                      "OCR failed on the uploaded estimate; cannot extract line items",
                      new Document("stage", "ocr").append("document", "estimate.pdf")), "Error"))),
              new SeedRun("Underwriting C-2087", List.of(
                  new SeedEvent(new Payload.ElicitationRequested(
                      "Additional underwriting needed before payout",
                      Map.of("Claim ID", "C-2087", "Amount", "$15,000"), List.of(), UNDERWRITING_FIELDS,
                      List.of(
                          new FieldBid("decision", "escalate", 0.84,
                              "Amount exceeds the auto-approve threshold."),
                          new FieldBid("risk_score", 7, 0.78, null)))))))),

      new SeedAgent("Incident Response v1",
          """
              Coordinate one production incident.

              1. Read the incident from the run's events and input (incident id, severity, affected systems).
              2. When an escalation approval is decided: approved — record that the VP was paged and move the run to \
              In Progress; rejected — note the reason and continue handling the incident at the on-call level.
              3. If the postmortem details are not on the run yet, ask the on-call engineer for them with \
              requestElicitation (affected systems, timeline, customer impact). When they arrive, record a summary \
              action with them, then move the run to Complete.
              4. An incident that cannot be resolved is an exception; report it and move the run to Error.
              """,
          List.of(
              new SeedRun("On-Call Triage", List.of(
                  new SeedEvent(new Payload.Note("Waiting on VP approval (out of office, ETA 2h).", false)),
                  new SeedEvent(new Payload.Action("Initial incident triage by on-call SRE",
                      new Document("assignedTo", "sre-team").append("category", "infrastructure"),
                      new WorkingPatch(
                          new MetadataPatch(new Document("triageComplete", true), new Document(), List.of()),
                          List.of()),
                      OutputPatch.empty(), List.of())),
                  new SeedEvent(new Payload.ApprovalRequested(
                      "Approve incident escalation to VP Engineering",
                      Map.of("Incident", "INC-5024", "Severity", "CRITICAL"), List.of(),
                      new ApprovalRecommendation(
                          new Outcome(OutcomeType.ESCALATE, "SLA breach imminent — page the VP.", null), 0.95,
                          "Error budget exhausted and customer traffic is affected."))))),
              new SeedRun("INC-5024 DB outage",
                  new RunData(new Document("incidentId", "INC-5024").append("severity", "critical"), List.of(), ""),
                  List.of(
                      new SeedEvent(
                          new Payload.Note("Primary replica unreachable; failover in progress.", false)),
                      new SeedEvent(new Payload.ElicitationRequested(
                          "Capture incident details for the postmortem", Map.of("Incident", "INC-5024"), List.of(),
                          INCIDENT_FIELDS,
                          List.of(new FieldBid("systems", List.of("db", "api"), 0.9,
                              "Errors concentrated on DB-backed endpoints.")))))))),

      new SeedAgent("Agent Demo: Expense Approval", EXPENSE_APPROVAL_INSTRUCTIONS,
          List.of(new SeedRun("Offsite venue deposit",
              new RunData(EXPENSE_APPROVAL_INPUT, List.of(), ""), List.of()))),

      new SeedAgent("Agent Demo: Vendor Check", VENDOR_CHECK_INSTRUCTIONS,
          List.of(new SeedRun("Shack15 site check",
              new RunData(VENDOR_CHECK_INPUT, List.of(), ""), List.of()))),

      new SeedAgent("Agent Demo: Data Crunch", DATA_CRUNCH_INSTRUCTIONS,
          List.of(new SeedRun("Q3 spend summary",
              new RunData(DATA_CRUNCH_INPUT, List.of(), ""), List.of()))));
}
