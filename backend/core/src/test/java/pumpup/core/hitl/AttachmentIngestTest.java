package pumpup.core.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.run.RunRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.Upload.Owner;
import pumpup.infra.config.properties.UploadProps;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`, real Mongo) for the attach plumbing inside the ingest
/// transaction: a contributed upload id is unioned onto the run (label-keyed — a same-named file
/// replaces and releases the old upload), persisted on the event, and the upload is claimed (expiry
/// cleared + back-refs); bad/foreign ids are structured rejections that roll the event back.
class AttachmentIngestTest extends BaseIntegrationTest {

  @Autowired
  EventIngestService ingest;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  UploadProps props;
  @Autowired
  Clock clock;

  private Tenant tenant;
  private Agent demo;
  private ObjectId runId;

  /// Tenant, a demo agent and a fresh run on it, for the attach tests below.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    demo = agentRepository.insert(Agent.create(new ObjectId(), "Demo"));
    runId = runService.createRun(demo, "Case", RunData.empty(), new Origin.ManualOrigin()).id();
  }

  /// Ingest an agent `action` adding the given upload ids to the run's working files, all labelled `doc`.
  private Event ingestAction(List<ObjectId> attachmentIds) {
    var attachments = attachmentIds.stream().map(id -> new Attachment(id, "doc")).toList();
    return ingestFiles(attachments, List.of());
  }

  /// Ingest an agent `action` adding `working` to the working files and `output` to the output files.
  private Event ingestFiles(List<Attachment> working, List<Attachment> output) {
    var payload = new Payload.Action("did", new Document(), new WorkingPatch(Types.MetadataPatch.empty(), working),
        new OutputPatch(Types.MetadataPatch.empty(), output, List.of(), null), List.of());
    return ingest.ingest(demo, runId, Types.Actor.AGENT, payload, null);
  }

  /// Attaching an upload id unions it onto the run's working files, claims the upload, and stamps
  /// the id on the event payload for audit.
  @Test
  void uploadIdIsUnionedClaimedAndStampedOnTheEvent() {
    var upload = seedUpload(tenant.id());

    var event = ingestAction(List.of(upload.id()));

    var run = runRepository.findById(runId).orElseThrow();
    assertEquals(List.of(upload.id()), run.working().files().stream().map(Types.Attachment::uploadId).toList(),
        "id unioned onto the run");
    var actionPayload = assertInstanceOf(Payload.Action.class, event.payload());
    assertEquals(List.of(upload.id()),
        actionPayload.working().addFiles().stream().map(Types.Attachment::uploadId).toList(),
        "id persisted on the event payload for audit");

    var claimed = uploadRepository.findById(upload.id()).orElseThrow();
    assertNull(claimed.expiresAt(), "orphan deadline cleared on attach");
    assertEquals(new Owner.Run(run.id(), event.id()), claimed.owner());
  }

  /// Attaching a file under an already-used label replaces that entry and releases the displaced
  /// upload back to its orphan TTL. The union's own rules are `FieldInvariantsTest`'s.
  @Test
  void sameLabelReplacesTheEntryAndReleasesTheDisplacedUpload() {
    var first = seedUpload(tenant.id());
    var second = seedUpload(tenant.id());
    ingestAction(List.of(first.id()));

    ingestAction(List.of(second.id()));

    var run = runRepository.findById(runId).orElseThrow();
    assertEquals(List.of(new Attachment(second.id(), "doc")), run.working().files(), "added wins on the label");
    var released = uploadRepository.findById(first.id()).orElseThrow();
    assertNull(released.owner(), "displaced upload's owner cleared");
    assertEquals(clock.instant().plus(props.orphanTtl()), released.expiresAt(), "orphan deadline restored");
    var claimed = uploadRepository.findById(second.id()).orElseThrow();
    assertEquals(run.id(), assertInstanceOf(Owner.Run.class, claimed.owner()).runId());
  }

  /// Publishing a working file moves it to output under the same upload id: the claim and its event stay, and
  /// nothing is released.
  @Test
  void publishingAWorkingFileMovesItAndKeepsItsUploadAndClaim() {
    var upload = seedUpload(tenant.id());
    var file = new Attachment(upload.id(), "report.md");
    var attached = ingestFiles(List.of(file), List.of());

    ingestFiles(List.of(), List.of(file));

    var run = runRepository.findByIdThrow(runId);
    assertTrue(run.working().files().isEmpty(), "a file name is in one area at a time");
    assertEquals(List.of(file), run.output().files());
    var claimed = uploadRepository.findById(upload.id()).orElseThrow();
    assertNull(claimed.expiresAt(), "a moved file is not released");
    assertEquals(new Owner.Run(runId, attached.id()), claimed.owner(), "the move re-uses the first claim");
  }

  /// A new upload published under a working file's name takes the name: the working upload is released.
  @Test
  void publishingANewFileUnderAWorkingNameReleasesTheWorkingUpload() {
    var draft = seedUpload(tenant.id());
    var result = seedUpload(tenant.id());
    ingestFiles(List.of(new Attachment(draft.id(), "report.md")), List.of());

    ingestFiles(List.of(), List.of(new Attachment(result.id(), "report.md")));

    var run = runRepository.findByIdThrow(runId);
    assertTrue(run.working().files().isEmpty());
    assertEquals(List.of(new Attachment(result.id(), "report.md")), run.output().files());
    var released = uploadRepository.findById(draft.id()).orElseThrow();
    assertNull(released.owner());
    assertEquals(clock.instant().plus(props.orphanTtl()), released.expiresAt(), "orphan deadline restored");
  }

  /// An output patch's `removeFiles` takes the named file off the run and releases its upload; the other stays.
  @Test
  void removingAnOutputFileReleasesItsUpload() {
    var old = seedUpload(tenant.id());
    var kept = seedUpload(tenant.id());
    ingestFiles(List.of(), List.of(new Attachment(old.id(), "old.md"), new Attachment(kept.id(), "kept.md")));

    var payload = new Payload.Action("removed", new Document(), WorkingPatch.empty(),
        new OutputPatch(Types.MetadataPatch.empty(), List.of(), List.of("old.md"), null), List.of());
    ingest.ingest(demo, runId, Types.Actor.AGENT, payload, null);

    var run = runRepository.findByIdThrow(runId);
    assertEquals(List.of(new Attachment(kept.id(), "kept.md")), run.output().files());
    var released = uploadRepository.findById(old.id()).orElseThrow();
    assertNull(released.owner());
    assertEquals(clock.instant().plus(props.orphanTtl()), released.expiresAt(), "orphan deadline restored");
    assertEquals(runId,
        assertInstanceOf(Owner.Run.class, uploadRepository.findById(kept.id()).orElseThrow().owner()).runId());
  }

  /// A person's file with the name of an output file is refused, and the output file stays published.
  @Test
  void aHumanFileCannotTakeTheNameOfAnOutputFile() {
    var result = seedUpload(tenant.id());
    var mine = seedUpload(tenant.id());
    var published = new Attachment(result.id(), "report.md");
    ingestFiles(List.of(), List.of(published));

    var payload = new Payload.Action("uploaded", new Document(),
        new WorkingPatch(Types.MetadataPatch.empty(), List.of(new Attachment(mine.id(), "report.md"))),
        OutputPatch.empty(),
        List.of());
    assertThrows(ValidationException.class, () -> ingest.ingest(demo, runId, Types.Actor.HUMAN, payload, null));

    var run = runRepository.findByIdThrow(runId);
    assertEquals(List.of(published), run.output().files());
    assertTrue(run.working().files().isEmpty());
    assertNull(uploadRepository.findById(mine.id()).orElseThrow().owner(), "the refused upload is not claimed");
  }

  /// A claimed upload can't be claimed again — by another run or an agent, whichever claimed it first.
  @Test
  void aClaimedUploadCannotBeClaimedAgain() {
    var runFile = seedUpload(tenant.id());
    var agentFile = seedUpload(tenant.id());
    ingestAction(List.of(runFile.id()));
    agentService.attachFiles(demo.id(), List.of(new Attachment(agentFile.id(), "spec")));
    // the rest of the test attaches to a second run
    runId = runService.createRun(demo, "Other case", RunData.empty(), new Origin.ManualOrigin()).id();

    assertThrows(ValidationException.class, () -> ingestAction(List.of(runFile.id())),
        "a run's file can't be attached to another run");
    assertThrows(ValidationException.class,
        () -> agentService.attachFiles(demo.id(), List.of(new Attachment(runFile.id(), "other"))),
        "a run-claimed upload is unusable to an agent");
    assertThrows(ValidationException.class, () -> ingestAction(List.of(agentFile.id())),
        "an agent-claimed upload is unusable to a run — its detach would let the sweep delete a run's blob");
    assertThrows(ValidationException.class,
        () -> agentService.attachFiles(demo.id(), List.of(new Attachment(agentFile.id(), "again"))),
        "an agent file can't be re-attached");
  }

  /// An unknown upload id is rejected and rolls the whole ingest back — nothing attaches.
  @Test
  void unknownUploadIdIsRejectedAndRollsBack() {
    assertThrows(ValidationException.class, () -> ingestAction(List.of(new ObjectId())));

    var run = runRepository.findById(runId).orElseThrow();
    assertTrue(run.working().files().isEmpty(), "rejected ingest attaches nothing");
  }

  /// A request may render only an upload a prior action already attached to the run — requests can't attach.
  @Test
  void aRequestRendersOnlyAFileAlreadyAttachedToTheRun() {
    var upload = seedUpload(tenant.id());
    var payload = new Payload.ApprovalRequested("s", Map.of(), List.of(upload.id()), null);
    assertThrows(ValidationException.class, () -> ingest.openRequest(demo, runId, payload),
        "a request that renders a file not attached to the run is rejected (requests can't attach)");

    ingestAction(List.of(upload.id())); // an action attaches the file to the run

    // the same request may now render it — it's on the run
    var event = ingest.openRequest(demo, runId, payload);
    assertEquals(List.of(upload.id()),
        ((Payload.ApprovalRequested) event.payload()).attachments(), "the request renders the attached file");
  }

  /// A request may render a file from any of the run's three areas. Input files are claimed at creation and
  /// can't be added to another area.
  @Test
  void aRequestMayRenderAFileFromInputWorkingOrOutput() {
    var given = seedUpload(tenant.id());
    var draft = seedUpload(tenant.id());
    var result = seedUpload(tenant.id());
    var input = new RunData(new Document(), List.of(new Attachment(given.id(), "order.pdf")), "");
    runId = runService.createRun(demo, "Case with input", input, new Origin.ManualOrigin()).id();
    assertEquals(runId,
        assertInstanceOf(Owner.Run.class, uploadRepository.findById(given.id()).orElseThrow().owner()).runId(),
        "input files are claimed");
    ingestFiles(List.of(new Attachment(draft.id(), "notes.md")), List.of(new Attachment(result.id(), "result.md")));

    var refs = List.of(given.id(), draft.id(), result.id());
    var event = ingest.openRequest(demo, runId, new Payload.ApprovalRequested("s", Map.of(), refs, null));

    assertEquals(refs, ((Payload.ApprovalRequested) event.payload()).attachments());
    assertThrows(ValidationException.class,
        () -> ingestFiles(List.of(new Attachment(given.id(), "copy.pdf")), List.of()),
        "an input upload can't be attached to working: input is read-only");
  }
}
