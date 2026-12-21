package pumpup.domain.data;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.PUDocMeta;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.AtomicPatch;
import pumpup.domain.data.TableService.RowCap;

import static org.junit.jupiter.api.Assertions.*;
import static pumpup.common.Utils.toNonNull;

/// Integration test (live Mongo): `TableService` — key and size checks, upsert and patch, the field list, find scoped
/// and aggregate scoped to its table and tenant, the filter and pipeline allowlists, and the cascades.
class TableServiceTest extends BaseIntegrationTest {

  @Autowired
  TableService tableService;
  @Autowired
  ProjectService projectService;
  @Autowired
  TableRepository tableRepository;
  @Autowired
  TableRowRepository tableRowRepository;

  private Project project;
  private Table table;

  /// An authenticated tenant with one project and one table keyed by `listing_id`.
  @BeforeEach
  void setUp() {
    authAsAgent();
    project = projectService.createProject("Watch hunt", Project.DEFAULT_ICON, "", new Document(), List.of());
    table = tableService.createTable(project.id(), "Seen listings", "One row per listing checked", "listing_id");
  }

  /// A second insert with the same key is refused; a number or missing key is refused.
  @Test
  void insertRefusesDuplicateAndNonTextKeys() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1").append("price", 100)));

    assertThrows(ConflictException.class,
        () -> tableService.insertRows(table, List.of(new Document("listing_id", "a1"))));
    assertThrows(ValidationException.class,
        () -> tableService.insertRows(table, List.of(new Document("listing_id", 123))));
    assertThrows(ValidationException.class, () -> tableService.insertRows(table, List.of(new Document("price", 1))));
    assertEquals(1, tableRowRepository.countByTableId(table.id()));
  }

  /// A bulk insert with a key already in the table, or one repeated in the batch, writes no row; the error names
  /// the row.
  @Test
  void insertRowsIsAllOrNothing() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a2")));
    var clash = List.of(new Document("listing_id", "a1"), new Document("listing_id", "a2"));
    var taken = assertThrows(ConflictException.class, () -> tableService.insertRows(table, clash));
    assertTrue(taken.getMessage().startsWith("row 1:"), taken.getMessage());

    var repeated = List.of(new Document("listing_id", "b1"), new Document("listing_id", "b1"));
    var twice = assertThrows(ValidationException.class, () -> tableService.insertRows(table, repeated));
    assertEquals("row 1 repeats key b1 of row 0", twice.getMessage());
    assertEquals(1, tableRowRepository.countByTableId(table.id()));

    tableService.insertRows(table, List.of(new Document("listing_id", "c1").append("price", 5),
        new Document("listing_id", "c2").append("brand", "omega")));
    assertEquals(3, tableRowRepository.countByTableId(table.id()));
    var fields = tableRepository.findByIdThrow(table.id()).fields();
    assertEquals(List.of("listing_id", "price", "brand"), List.copyOf(fields));
  }

  /// A bulk upsert replaces existing rows and adds new ones; a bad row anywhere writes none.
  @Test
  void upsertRowsIsAllOrNothing() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1").append("price", 1).append("old", true)));
    var bad = List.of(new Document("listing_id", "a1").append("price", 2),
        new Document("listing_id", "a2").append("notes", "x".repeat(Table.ROW_MAX_BYTES)));
    var refused = assertThrows(ValidationException.class, () -> tableService.upsertRows(table, bad));
    assertTrue(refused.getMessage().startsWith("row 1 too large"), refused.getMessage());

    tableService.upsertRows(table, List.of(new Document("listing_id", "a1").append("price", 2),
        new Document("listing_id", "a2").append("price", 3)));
    var found = tableService.findRows(table, new Document(), new Document("listing_id", 1), List.of(), null,
        RowCap.TOOL);
    var expected = List.of(new Document("listing_id", "a1").append("price", 2),
        new Document("listing_id", "a2").append("price", 3));
    assertEquals(expected, found);
  }

  /// A bulk update applies every patch, or none when one row is missing; a held setOnce key leaves its row alone.
  @Test
  void updateRowsIsAllOrNothing() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1").append("checks", 0),
        new Document("listing_id", "a2").append("owner", "run1")));
    var inc = AtomicPatch.empty().withInc(new Document("checks", 1));
    var missing = new LinkedHashMap<String, AtomicPatch>();
    missing.put("a1", inc);
    missing.put("zz", inc);
    assertThrows(ResourceNotFoundException.class, () -> tableService.updateRows(table, missing));
    var a1 = tableService.findRows(table, new Document("listing_id", "a1"), new Document(), List.of(), null,
        RowCap.TOOL);
    assertEquals(0, a1.getFirst().get("checks"), "the first patch was undone");

    var patches = new LinkedHashMap<String, AtomicPatch>();
    patches.put("a1", inc);
    patches.put("a2", AtomicPatch.empty().withSetOnce(new Document("owner", "run2")));
    var results = tableService.updateRows(table, patches);
    assertEquals(List.of(true, false), results.stream().map(TableService.RowResult::applied).toList());
    assertEquals(1, results.getFirst().row().get("checks"));
  }

  /// A sandbox read returns past the tools' cap.
  @Test
  void sandboxReadsPassTheToolCap() {
    var rows = IntStream.rangeClosed(0, TableService.FIND_MAX_LIMIT)
        .mapToObj(i -> new Document("listing_id", "a%d".formatted(i))).toList();
    tableService.insertRows(table, rows);

    var all = tableService.findRows(table, new Document(), new Document(), List.of(), null, RowCap.SANDBOX);
    var aggregated = tableService.aggregateRows(table, List.of(), RowCap.SANDBOX);
    assertEquals(rows.size(), all.size());
    assertEquals(rows.size(), aggregated.size());
  }

  /// Pages hold the newest rows first, with the table's total row count.
  @Test
  void pageRowsNewestFirst() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1")));
    tableService.insertRows(table, List.of(new Document("listing_id", "a2")));
    tableService.insertRows(table, List.of(new Document("listing_id", "a3")));

    var first = tableService.pageRows(table, 0, 2);
    var second = tableService.pageRows(table, 1, 2);

    assertEquals(3, first.total());
    assertEquals(List.of("a3", "a2"), first.rows().stream().map(r -> r.getString("listing_id")).toList());
    assertEquals(List.of("a1"), second.rows().stream().map(r -> r.getString("listing_id")).toList());
  }

  /// Upsert inserts, then replaces the whole data of the row with the key.
  @Test
  void upsertReplacesTheRow() {
    tableService.upsertRows(table,
        List.of(new Document("listing_id", "a1").append("price", 100).append("seller", "x")));
    tableService.upsertRows(table, List.of(new Document("listing_id", "a1").append("price", 90)));

    var replaced = tableRowRepository.findAll().stream().filter(r -> r.tableId().equals(table.id())).findFirst()
        .orElseThrow();
    assertEquals(new Document("listing_id", "a1").append("price", 90), replaced.data());
    assertEquals(project.id(), replaced.projectId());
    assertEquals(1, tableRowRepository.countByTableId(table.id()));
  }

  /// `inc` adds to a row field; a held setOnce applies nothing; the key field cannot be patched; no row 404s.
  @Test
  void updateRowPatchesFields() {
    tableService.insertRows(table,
        List.of(new Document("listing_id", "a1").append("checks", 1).append("owner", "run1")));

    var incd = tableService.updateRow(table, "a1", AtomicPatch.empty().withInc(new Document("checks", 2)));
    assertTrue(incd.applied());
    assertEquals(3, incd.row().get("checks"));

    var held = tableService.updateRow(table, "a1", AtomicPatch.empty().withSet(new Document("checks", 9))
        .withSetOnce(new Document("owner", "run2")));
    assertFalse(held.applied());
    assertEquals(3, held.row().get("checks"), "nothing applied");

    assertThrows(ValidationException.class, () -> tableService.updateRow(table, "a1",
        AtomicPatch.empty().withSet(new Document("listing_id", "b2"))));
    assertThrows(ResourceNotFoundException.class, () -> tableService.updateRow(table, "zz",
        AtomicPatch.empty().withInc(new Document("checks", 1))));
  }

  /// Row data over 8 KB is refused on insert, a patch that could pass the cap is refused, and so is one over it alone.
  @Test
  void sizeCapRefusesBigRows() {
    var big = "x".repeat(Table.ROW_MAX_BYTES);
    assertThrows(ValidationException.class, () -> tableService.insertRows(table,
        List.of(new Document("listing_id", "a1").append("notes", big))));

    tableService.insertRows(table, List.of(new Document("listing_id", "a1").append("notes", "x".repeat(8000))));
    assertThrows(ValidationException.class, () -> tableService.updateRow(table, "a1",
        AtomicPatch.empty().withSet(new Document("more", "y".repeat(500)))));

    // a change too big alone is refused as such, not as a full row
    var tooBig = assertThrows(ValidationException.class, () -> tableService.updateRow(table, "a1",
        AtomicPatch.empty().withSet(new Document("more", big))));
    assertTrue(tooBig.getMessage().startsWith("change too large"));
  }

  /// Delete removes the row; a second delete 404s.
  @Test
  void deleteRow() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1")));
    tableService.deleteRow(table, "a1");

    assertEquals(0, tableRowRepository.countByTableId(table.id()));
    assertThrows(ResourceNotFoundException.class, () -> tableService.deleteRow(table, "a1"));
  }

  /// Find filters, sorts and limits over the data of this table's rows only.
  @Test
  void findStaysInTheTable() {
    for (var i = 1; i <= 5; i++)
      tableService.insertRows(table, List.of(new Document("listing_id", "a%d".formatted(i)).append("price", i * 10)));
    var other = tableService.createTable(project.id(), "Approved", "", "listing_id");
    tableService.insertRows(other, List.of(new Document("listing_id", "a9").append("price", 99)));

    var filter = Document.parse("{price: {$gte: 20}}");
    var found = tableService.findRows(table, filter, new Document("price", -1), List.of(), 3, RowCap.TOOL);
    var prices = found.stream().map(row -> row.get("price")).toList();
    assertEquals(List.of(50, 40, 30), prices);
    assertFalse(found.getFirst().containsKey("tableId"), "only the data comes back");
  }

  /// Named fields return only those fields of each row, nested paths included.
  @Test
  void findReturnsOnlyTheNamedFields() {
    var row = new Document("listing_id", "a1").append("price", 10).append("seller", new Document("name", "x")
        .append("rating", 5));
    tableService.insertRows(table, List.of(row));

    var found = tableService.findRows(table, new Document(), new Document(), List.of("listing_id", "seller.name"),
        null, RowCap.TOOL);

    var expected = new Document("listing_id", "a1").append("seller", new Document("name", "x"));
    assertEquals(List.of(expected), found);
  }

  /// `$where`, `$expr` and `$function` are refused, nested too; a bad sort is refused.
  @Test
  void filterAllowlist() {
    TableService.checkFilter(Document.parse("{$or: [{price: {$gt: 1}}, {tags: {$elemMatch: {$in: ['a']}}}]}"));

    assertThrows(ValidationException.class, () -> TableService.checkFilter(Document.parse("{$where: 'true'}")));
    assertThrows(ValidationException.class,
        () -> TableService.checkFilter(Document.parse("{$and: [{$expr: {$gt: ['$a', 1]}}]}")));
    assertThrows(ValidationException.class,
        () -> TableService.checkFilter(Document.parse("{a: {$not: {$function: {body: 'x'}}}}")));
    assertThrows(ValidationException.class, () -> TableService.checkSort(Document.parse("{price: 2}")));
  }

  /// A group-by counts over the data of this table's rows only.
  @Test
  void aggregateStaysInTheTable() {
    for (var brand : List.of("rolex", "rolex", "omega"))
      tableService.insertRows(table, List.of(new Document("listing_id", "a%s".formatted(UUID.randomUUID()))
          .append("brand", brand).append("status", "approved")));
    tableService.insertRows(table,
        List.of(new Document("listing_id", "r1").append("brand", "omega").append("status", "seen")));
    var other = tableService.createTable(project.id(), "Approved", "", "listing_id");
    tableService.insertRows(other, List.of(new Document("listing_id", "o1").append("brand", "rolex").append("status",
        "approved")));

    var stages = TableService.parsePipelineJson("""
        [{"$match": {"status": "approved"}}, {"$group": {"_id": "$brand", "n": {"$sum": 1}}}, {"$sort": {"n": -1}}]""",
        "pipeline");
    var found = tableService.aggregateRows(table, stages, RowCap.TOOL);

    var expected = List.of(new Document("_id", "rolex").append("n", 2), new Document("_id", "omega").append("n", 1));
    assertEquals(expected, found);
  }

  /// The server cap holds over a caller's larger limit.
  @Test
  void aggregateCapsResults() {
    for (var i = 0; i <= TableService.FIND_MAX_LIMIT; i++)
      tableService.insertRows(table, List.of(new Document("listing_id", "a%d".formatted(i))));

    var stages = TableService.parsePipelineJson("[{\"$limit\": 500}]", "pipeline");
    var found = tableService.aggregateRows(table, stages, RowCap.TOOL);

    assertEquals(TableService.FIND_MAX_LIMIT, found.size());
  }

  /// Only allowlisted one-key stages pass; a banned operator is refused at any depth; `$expr` passes.
  @Test
  void pipelineAllowlist() {
    TableService.checkPipeline(TableService.parsePipelineJson(
        "[{$match: {$expr: {$gt: ['$a', 1]}}}, {$unwind: '$tags'}, {$count: 'n'}]", "pipeline"));

    var refused = List.of("[{$lookup: {from: 'tableRow', as: 'x'}}]",
        "[{$match: {a: 1}, $sort: {a: 1}}]",
        "[{$match: {$and: [{a: {$not: {$where: 'true'}}}]}}]",
        "[{$group: {_id: null, x: {$max: {$function: {body: 'x', args: [], lang: 'js'}}}}}]",
        "[{$project: {a: [{$merge: 'x'}]}}]",
        "[{$project: {a: {$size: {$range: [0, 1000000]}}}}]");
    refused.forEach(json -> {
      var stages = TableService.parsePipelineJson(json, "pipeline");
      assertThrows(ValidationException.class, () -> TableService.checkPipeline(stages), json);
    });
  }

  /// A pipeline is a JSON array of objects; blank text, an object or a non-object stage is refused.
  @Test
  void parsePipelineRefusesNonArrays() {
    assertThrows(ValidationException.class, () -> TableService.parsePipelineJson(" ", "pipeline"));
    assertThrows(ValidationException.class, () -> TableService.parsePipelineJson("{$match: {}}", "pipeline"));
    assertThrows(ValidationException.class, () -> TableService.parsePipelineJson("[{$match: {}}, 1]", "pipeline"));
    var bad = assertThrows(ValidationException.class,
        () -> TableService.parsePipelineJson("[{$match: {}]", "pipeline"));
    assertTrue(bad.getMessage().startsWith("pipeline is not a JSON array of stages"), bad.getMessage());
  }

  /// Fields grow with each write in first-seen order; clearing the rows resets them.
  @Test
  void fieldsGrowAndClearResets() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1").append("price", 1)));
    tableService.upsertRows(table, List.of(new Document("listing_id", "a2").append("seller", "x")));
    tableService.updateRow(table, "a1", AtomicPatch.empty().withInc(new Document("checks", 1)));

    var grown = tableRepository.findByIdThrow(table.id());
    assertEquals(List.of("listing_id", "price", "seller", "checks"), List.copyOf(grown.fields()));

    var cleared = tableService.clearRows(table.id());
    assertTrue(cleared.fields().isEmpty());
    assertEquals(0, tableRowRepository.countByTableId(table.id()));
  }

  /// A new key field is refused while the table has rows, and allowed once they are cleared.
  @Test
  void keyFieldChangeNeedsNoRows() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1")));

    assertThrows(ConflictException.class,
        () -> tableService.updateTable(table.id(), "Seen listings", "", "url"));
    tableService.clearRows(table.id());
    var updated = tableService.updateTable(table.id(), "Seen", "Checked listings", "url");
    assertEquals("url", updated.keyField());
    assertEquals("Seen", updated.name());
  }

  /// Deleting the project deletes its tables and rows.
  @Test
  void projectDeleteCascades() {
    tableService.insertRows(table, List.of(new Document("listing_id", "a1")));
    projectService.deleteProject(project.id());

    assertTrue(tableRepository.findByProjectIdOrderByIdAsc(project.id()).isEmpty());
    assertEquals(0, tableRowRepository.countByTableId(table.id()));
  }
}
