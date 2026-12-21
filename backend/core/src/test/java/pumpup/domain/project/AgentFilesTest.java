package pumpup.domain.project;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.Upload.Owner;
import pumpup.infra.config.properties.UploadProps;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo, `@SpringBootTest`): agent context files — attach claims, dedups
/// and rejects atomically (a same-named file replaces and releases the old upload), detach re-orphans
/// the upload, and every file write moves the revision. Re-claim rejection is `AttachmentIngestTest`'s.
class AgentFilesTest extends BaseIntegrationTest {

  @Autowired
  AgentService agentService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  UploadProps props;
  @Autowired
  Clock clock;

  private Tenant tenant;
  private Agent demo;

  /// Leaves an authenticated tenant and a fresh agent ready for each test.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    demo = agentRepository.insert(Agent.create(new ObjectId(), "Demo"));
  }

  /// Attach claims each upload, dedups a repeated entry within one batch, and bumps the agent's version.
  @Test
  void attachClaimsTheUploadDedupsAndBumpsVersion() {
    var upload = seedUpload(tenant.id());

    var attached = agentService.attachFiles(demo.id(),
        List.of(new Attachment(upload.id(), "spec"), new Attachment(upload.id(), "spec")));

    assertEquals(List.of(new Attachment(upload.id(), "spec")), attached.files(),
        "a repeated entry in one batch dedups, claimed once");
    assertEquals(2, attached.version(), "a file write invalidates the agent's cached context");

    var claimed = uploadRepository.findById(upload.id()).orElseThrow();
    assertNull(claimed.expiresAt(), "orphan deadline cleared on attach");
    assertEquals(new Owner.Agent(demo.id()), claimed.owner());
  }

  /// Attaching a new upload under an already-used label replaces the file and releases the displaced upload.
  @Test
  void sameLabelReplacesTheFileAndReleasesTheDisplacedUpload() {
    var first = seedUpload(tenant.id());
    var second = seedUpload(tenant.id());
    agentService.attachFiles(demo.id(), List.of(new Attachment(first.id(), "spec")));

    var attached = agentService.attachFiles(demo.id(), List.of(new Attachment(second.id(), "spec")));

    assertEquals(List.of(new Attachment(second.id(), "spec")), attached.files(), "added wins on the label");
    var released = uploadRepository.findById(first.id()).orElseThrow();
    assertNull(released.owner(), "displaced upload's owner cleared");
    assertEquals(clock.instant().plus(props.orphanTtl()), released.expiresAt(), "orphan deadline restored");
    var claimed = uploadRepository.findById(second.id()).orElseThrow();
    assertEquals(new Owner.Agent(demo.id()), claimed.owner());
  }

  /// One bad upload id in the batch rejects the whole attach, and nothing in the batch is claimed or attached.
  @Test
  void aBadIdRejectsTheWholeBatchAtomically() {
    var good = seedUpload(tenant.id());

    assertThrows(ValidationException.class, () -> agentService.attachFiles(demo.id(),
        List.of(new Attachment(good.id(), "ok"), new Attachment(new ObjectId(), "ghost"))));

    var agent = agentRepository.findByIdThrow(demo.id());
    assertTrue(agent.files().isEmpty(), "rejected batch attaches nothing");
    assertEquals(1, agent.version());
    var untouched = uploadRepository.findById(good.id()).orElseThrow();
    assertNotNull(untouched.expiresAt(), "the good upload's claim rolled back with the batch");
  }

  /// Detach re-orphans the upload with a restored TTL, for the sweep to delete.
  @Test
  void detachReorphansTheUpload() {
    var upload = seedUpload(tenant.id());
    agentService.attachFiles(demo.id(), List.of(new Attachment(upload.id(), "spec")));

    var detached = agentService.detachFile(demo.id(), upload.id());

    assertTrue(detached.files().isEmpty());
    assertEquals(3, detached.version());
    var orphaned = uploadRepository.findById(upload.id()).orElseThrow();
    assertNull(orphaned.owner());
    assertEquals(clock.instant().plus(props.orphanTtl()), orphaned.expiresAt(), "orphan deadline restored");
  }

  /// Detaching an upload that isn't on the agent's file list is rejected.
  @Test
  void detachingANonFileIsRejected() {
    assertThrows(ValidationException.class, () -> agentService.detachFile(demo.id(), new ObjectId()),
        "an upload that isn't on the agent's file list can't be detached");
  }
}
