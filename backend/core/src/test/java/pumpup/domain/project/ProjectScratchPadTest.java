package pumpup.domain.project;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.AtomicPatch;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static pumpup.common.Utils.mkPath;

/// Integration test (live Mongo): `ProjectService#patchScratchPad` — each operation lands, `setOnce` is all or
/// nothing,
/// the size cap refuses growth but not an unset, and a write leaves the project version alone.
class ProjectScratchPadTest extends BaseIntegrationTest {

  @Autowired
  ProjectService projectService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  MongoTemplate mongoTemplate;

  private Project project;

  /// An authenticated tenant with one fresh project.
  @BeforeEach
  void setUp() {
    authAsAgent();
    project = projectService.createProject("Watch hunt", Project.DEFAULT_ICON, "", new Document(), List.of());
  }

  /// Every operation lands in one write, and the version does not move.
  @Test
  void eachOperationLands() {
    var seed = AtomicPatch.empty().withSet(new Document("gone", 1)).withAppend(new Document("log", "a"))
        .withAddToSet(new Document("seen", List.of("x")));
    projectService.patchScratchPad(project.id(), seed);

    var patch = AtomicPatch.empty().withSet(new Document("last", "y")).withSetOnce(new Document("lock", "run1"))
        .withUnset(List.of("gone")).withInc(new Document("checked", 2))
        .withAppend(new Document("log", List.of("b", "c"))).withAddToSet(new Document("seen", List.of("x", "z")));
    var result = projectService.patchScratchPad(project.id(), patch);

    assertTrue(result.applied());
    var expected = new Document("log", List.of("a", "b", "c")).append("seen", List.of("x", "z"))
        .append("last", "y").append("lock", "run1").append("checked", 2);
    assertEquals(expected, result.scratchPad());
    var stored = projectRepository.findByIdThrow(project.id());
    assertEquals(expected, stored.scratchPad(), "persisted");
    assertEquals(project.version(), stored.version(), "a scratch write does not move the version");
  }

  /// A held setOnce key applies nothing else in the call and returns the pad; an unset frees it.
  @Test
  void setOnceIsAllOrNothing() {
    projectService.patchScratchPad(project.id(), AtomicPatch.empty().withSetOnce(new Document("lock", "run1")));

    var second = AtomicPatch.empty().withSet(new Document("other", 1))
        .withSetOnce(new Document("lock", "run2").append("free", "run2"));
    var refused = projectService.patchScratchPad(project.id(), second);
    assertFalse(refused.applied());
    assertEquals(new Document("lock", "run1"), refused.scratchPad(), "nothing applied; the holder shows");

    projectService.patchScratchPad(project.id(), AtomicPatch.empty().withUnset(List.of("lock")));
    var retaken = projectService.patchScratchPad(project.id(),
        AtomicPatch.empty().withSetOnce(new Document("lock", "run2")));
    assertTrue(retaken.applied());
    assertEquals("run2", retaken.scratchPad().get("lock"));
  }

  /// A write that could pass the cap is refused; an unset-only write still passes.
  @Test
  void capRefusesGrowthButNotUnset() {
    var big = "x".repeat(Project.SCRATCH_PAD_MAX_BYTES - 100);
    projectService.patchScratchPad(project.id(), AtomicPatch.empty().withSet(new Document("big", big)));

    assertThrows(ValidationException.class,
        () -> projectService.patchScratchPad(project.id(),
            AtomicPatch.empty().withSet(new Document("more", "y".repeat(200)))));
    var freed = projectService.patchScratchPad(project.id(), AtomicPatch.empty().withUnset(List.of("big")));
    assertTrue(freed.applied());
    assertEquals(new Document(), freed.scratchPad());
  }

  /// A pad already over the cap (an append can outgrow its estimate) still takes an unset-only write.
  @Test
  void unsetPassesOverTheCap() {
    var over = new Document("big", "x".repeat(Project.SCRATCH_PAD_MAX_BYTES));
    var update = Update.update(mkPath(Project::scratchPad), over);
    mongoTemplate.updateFirst(query(where(Project::id).is(project.id())), update, Project.class);

    var freed = projectService.patchScratchPad(project.id(), AtomicPatch.empty().withUnset(List.of("big")));
    assertTrue(freed.applied());
    assertEquals(new Document(), freed.scratchPad());
  }

  /// Mongo's own type error (`$inc` on a string) comes back as an exception.
  @Test
  void incOnAStringFails() {
    projectService.patchScratchPad(project.id(), AtomicPatch.empty().withSet(new Document("n", "one")));
    var inc = AtomicPatch.empty().withInc(new Document("n", 1));
    assertThrows(DataAccessException.class, () -> projectService.patchScratchPad(project.id(), inc));
  }
}
