package pumpup.domain.data;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.bson.json.JsonParseException;
import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.MongoExpression;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.DiskUse;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.services.TxnConflictRetry;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.AtomicPatch;
import pumpup.external.AppEvents.ProjectChanged;
import pumpup.external.AppEvents.ProjectDeleted;
import pumpup.external.AnalyticsService;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static pumpup.common.Utils.mkPath;

/// Data-ops for project tables and their rows, with the checks every caller shares. Callers check the project scope.
/// Row writes publish no [ProjectChanged]: open tabs refetch rows on focus.
@Service
@RequiredArgsConstructor
public class TableService {

  /// The rows a find returns when the caller gives no limit.
  public static final int FIND_DEFAULT_LIMIT = 20;
  /// The most rows one find returns.
  public static final int FIND_MAX_LIMIT = 100;
  /// The most rows one sandbox read returns.
  public static final int SANDBOX_MAX_ROWS = 10_000;
  /// The query operators a find filter may use, space-separated, as the tool descriptions list them.
  public static final String FILTER_OPERATOR_NAMES = "$and $or $nor $not $eq $ne $gt $gte $lt $lte $in $nin $exists "
      + "$type $regex $options $size $all $elemMatch";
  /// [#FILTER_OPERATOR_NAMES] as a set; everything else (`$where`, `$expr`, `$function`, …) is refused.
  static final Set<String> FILTER_OPERATORS = Set.of(FILTER_OPERATOR_NAMES.split(" "));
  /// The stages an aggregation pipeline may use, space-separated, as the tool descriptions list them.
  public static final String STAGE_NAMES = "$match $group $project $sort $limit $count $unwind";
  /// [#STAGE_NAMES] as a set; every other stage (`$lookup`, `$out`, `$merge`, …) is refused.
  static final Set<String> STAGES = Set.of(STAGE_NAMES.split(" "));
  /// Operators refused at any depth of a pipeline: writes, anything that runs JS, and the builders of big values.
  static final Set<String> BANNED_OPERATORS = Set.of("$out", "$merge", "$where", "$function", "$accumulator", "$range",
      "$reduce");

  private final TableRepository tableRepository;
  private final TableRowRepository tableRowRepository;
  private final MongoTemplate mongoTemplate;
  private final ApplicationEventPublisher publisher;
  private final AnalyticsService analytics;
  private final TransactionTemplate transactionTemplate;

  /* Definitions */

  /// A table and how many rows it holds.
  public record TableCount(Table table, long rows) {
  }

  /// A project's tables, oldest first, each with its row count.
  public List<TableCount> findTableCounts(ObjectId projectId) {
    // one count per table: a project has few
    return tableRepository.findByProjectIdOrderByIdAsc(projectId).stream()
        .map(t -> new TableCount(t, tableRowRepository.countByTableId(t.id())))
        .toList();
  }

  /// The project's table named `name`, or a 404 naming it.
  public Table findTable(ObjectId projectId, String name) {
    return tableRepository.findByProjectIdAndName(projectId, name)
        .orElseThrow(() -> new ResourceNotFoundException("no table named %s".formatted(name)));
  }

  /// Create a table on the project; a name already in the project is a duplicate key.
  public Table createTable(ObjectId projectId, String name, String description, String keyField) {
    var table = Table.create(projectId, name.trim(), description, keyField);
    var inserted = tableRepository.insert(table);
    publishChanged(inserted);
    capture("project:table_create", inserted);
    return inserted;
  }

  /// Replace a table's name, description and key field; a new key field is refused while the table has rows.
  public Table updateTable(ObjectId tableId, String name, String description, String keyField) {
    var table = tableRepository.findByIdThrow(tableId);
    if (!table.keyField().equals(keyField) && tableRowRepository.countByTableId(tableId) > 0)
      throw new ConflictException("table %s has rows keyed by %s; clear its rows before changing the key field"
          .formatted(table.name(), table.keyField()));
    // targeted, so a concurrent row write's field names survive
    var update = new Update().set(mkPath(Table::name), name.trim())
        .set(mkPath(Table::description), description)
        .set(mkPath(Table::keyField), keyField);
    var updated = findAndModifyTable(tableId, update);
    publishChanged(updated);
    capture("project:table_update", updated);
    return updated;
  }

  /// Delete a table and its rows.
  public void deleteTable(ObjectId tableId) {
    var table = tableRepository.findByIdThrow(tableId);
    tableRowRepository.deleteByTableId(tableId);
    tableRepository.delete(table);
    publishChanged(table);
    capture("project:table_delete", table);
  }

  /// Delete a table's rows and forget the field names they had.
  public Table clearRows(ObjectId tableId) {
    tableRowRepository.deleteByTableId(tableId);
    var update = new Update().set(mkPath(Table::fields), List.of());
    var cleared = findAndModifyTable(tableId, update);
    publishChanged(cleared);
    capture("project:table_clear", cleared);
    return cleared;
  }

  /// Delete every table of the deleted project with its rows, in the project-delete transaction.
  @EventListener
  public void onProjectDeleted(ProjectDeleted e) {
    tableRowRepository.deleteByProjectId(e.project().id());
    tableRepository.deleteByProjectId(e.project().id());
  }

  /// Apply `update` to the table and return it after; a bad id 404s.
  private Table findAndModifyTable(ObjectId tableId, Update update) {
    var byId = query(where(Table::id).is(tableId));
    var returnNew = FindAndModifyOptions.options().returnNew(true);
    var updated = mongoTemplate.findAndModify(byId, update, returnNew, Table.class);
    return switch (updated) {
      case null -> throw new ResourceNotFoundException("Unknown table: %s".formatted(tableId));
      case Table table -> table;
    };
  }

  /// Tell live tabs the table's project moved.
  private void publishChanged(Table table) {
    publisher.publishEvent(new ProjectChanged(table.projectId()));
  }

  /// An analytics `project:` event on the table, under the request user.
  private void capture(String event, Table table) {
    analytics.capture(event, Map.of("project_id", table.projectId().toString(), "table_id", table.id().toString()));
  }

  /* Row writes */

  /// A row after an update.
  ///
  /// @param applied false when a setOnce key was held, and nothing changed.
  /// @param row The row's data.
  public record RowResult(boolean applied, Document row) {
  }

  /// Apply an atomic patch to the fields of the row with `key`, all or nothing; refused when it names the key field
  /// or could pass the size cap.
  public RowResult updateRow(Table table, String key, AtomicPatch patch) {
    if (patch.isEmpty())
      throw new ValidationException("nothing to change: pass at least one operation");
    var patched = Stream.of(patch.set().keySet(), patch.setOnce().keySet(), patch.unset(), patch.inc().keySet(),
        patch.append().keySet(), patch.addToSet().keySet()).flatMap(Collection::stream).toList();
    if (patched.contains(table.keyField()))
      throw new ValidationException("the key field %s cannot change; delete the row and insert it again"
          .formatted(table.keyField()));
    var root = mkPath(TableRow::data);
    // one conditional update: setOnce keys free and room for the growth, else no match
    var query = mkByKey(table, key);
    if (!patch.isUnsetOnly()) {
      var growth = patch.calcGrowthBytes();
      if (growth > Table.ROW_MAX_BYTES)
        throw new ValidationException("change too large: %d of %d bytes; write less in one row".formatted(growth,
            Table.ROW_MAX_BYTES));
      var room = Table.ROW_MAX_BYTES - growth;
      MongoExpression fits = () -> new Document("$lte", List.of(new Document("$bsonSize", "$%s".formatted(root)),
          room));
      query.addCriteria(Criteria.expr(fits));
    }
    patch.mkFreeCriteria(root).forEach(query::addCriteria);
    var update = patch.mkUpdate(root);
    var returnNew = FindAndModifyOptions.options().returnNew(true);
    var updated = mongoTemplate.findAndModify(query, update, returnNew, TableRow.class);
    return switch (updated) {
      case null -> mkRefusal(table, key, patch);
      case TableRow row -> {
        // unset names stay: the column list only grows
        var written = patched.stream().filter(name -> !patch.unset().contains(name)).toList();
        addFields(table, written);
        yield new RowResult(true, row.data());
      }
    };
  }

  /// Why a row patch matched nothing: no row, a held setOnce key (the row back unchanged), or no room.
  private RowResult mkRefusal(Table table, String key, AtomicPatch patch) {
    var row = mongoTemplate.findOne(mkByKey(table, key), TableRow.class);
    if (row == null)
      throw new ResourceNotFoundException("table %s has no row with key %s".formatted(table.name(), key));
    var held = patch.findHeld(row.data());
    if (held.isEmpty()) {
      var size = AtomicPatch.calcBsonSize(row.data());
      throw new ValidationException("row full: %d of %d bytes; unset fields first".formatted(size,
          Table.ROW_MAX_BYTES));
    }
    return new RowResult(false, row.data());
  }

  /// Insert every row of `rows`, or none; refused before any write when a row is bad, repeats a key of the batch, or
  /// has a key already in the table. Returns the rows written.
  public int insertRows(Table table, List<Document> rows) {
    return doInTxn(() -> doInsertRows(table, rows));
  }

  /// One attempt of [#insertRows], inside its transaction.
  private int doInsertRows(Table table, List<Document> rows) {
    var keys = mkBatchKeys(table, rows);
    var byKeys = query(where(TableRow::tableId).is(table.id())).addCriteria(where(TableRow::key).in(keys));
    var taken = mongoTemplate.find(byKeys, TableRow.class);
    if (!taken.isEmpty()) {
      var key = taken.getFirst().key();
      throw new ConflictException("row %d: table %s has a row with key %s; upsert or update the row instead".formatted(
          keys.indexOf(key), table.name(), key));
    }
    var created = IntStream.range(0, rows.size()).mapToObj(i -> TableRow.create(table, keys.get(i), rows.get(i)))
        .toList();
    tableRowRepository.insert(created);
    addFields(table, rows.stream().flatMap(r -> r.keySet().stream()).toList());
    return rows.size();
  }

  /// Insert or replace every row of `rows`, or none; refused before any write when a row is bad or repeats a key of
  /// the batch. Returns the rows written.
  public int upsertRows(Table table, List<Document> rows) {
    return doInTxn(() -> doUpsertRows(table, rows));
  }

  /// One attempt of [#upsertRows], inside its transaction.
  private int doUpsertRows(Table table, List<Document> rows) {
    var keys = mkBatchKeys(table, rows);
    // one request; outside the tenant aspect, but each query names this table, whose tenant was checked on load
    var bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.ORDERED, TableRow.class);
    for (var i = 0; i < rows.size(); i++) {
      // the query's tableId and key fill a new row; the rest is set on insert only
      var update = new Update().set(mkPath(TableRow::data), rows.get(i))
          .setOnInsert(mkPath(TableRow::projectId), table.projectId());
      bulk.upsert(mkByKey(table, keys.get(i)), update);
    }
    bulk.execute();
    addFields(table, rows.stream().flatMap(r -> r.keySet().stream()).toList());
    return rows.size();
  }

  /// Apply each patch to the row with its key, all or nothing: a missing or full row undoes the batch, while a held
  /// setOnce key leaves that row unchanged. Returns each row's result, in the order of `patches`.
  public List<RowResult> updateRows(Table table, Map<String, AtomicPatch> patches) {
    return doInTxn(() -> patches.entrySet().stream().map(e -> updateRow(table, e.getKey(), e.getValue())).toList());
  }

  /// Run `write` as one transaction, again on a transient conflict with a concurrent write to the same table.
  private <T> T doInTxn(Supplier<T> write) {
    // every bulk write also updates the one Table document (addFields), so two writers of a table conflict
    return TxnConflictRetry.invoke(() -> Objects.requireNonNull(transactionTemplate.execute(_ -> write.get())));
  }

  /// Each row's key, after checking its key and size; refuses a key given twice. Errors name the row's index.
  private static List<String> mkBatchKeys(Table table, List<Document> rows) {
    var keys = new ArrayList<String>();
    for (var i = 0; i < rows.size(); i++) {
      var key = mkCheckedKey(table, rows.get(i), i);
      if (keys.contains(key))
        throw new ValidationException("row %d repeats key %s of row %d".formatted(i, key, keys.indexOf(key)));
      keys.add(key);
    }
    return keys;
  }

  /// The key of row `index` of a batch: the key field's value, which must be text; refuses data over
  /// [Table#ROW_MAX_BYTES].
  private static String mkCheckedKey(Table table, Document row, int index) {
    var field = table.keyField();
    var key = switch (row.get(field)) {
      case String text when !text.isBlank() -> text;
      case Number number -> throw new ValidationException("row %d: key field %s must be text: write \"%s\"".formatted(
          index, field, number));
      case null, default -> throw new ValidationException("row %d needs non-blank text in the key field %s"
          .formatted(index, field));
    };
    var size = AtomicPatch.calcBsonSize(row);
    if (size > Table.ROW_MAX_BYTES)
      throw new ValidationException("row %d too large: %d of %d bytes".formatted(index, size, Table.ROW_MAX_BYTES));
    return key;
  }

  /// Delete the row with `key`; no such row 404s.
  public void deleteRow(Table table, String key) {
    var deleted = mongoTemplate.remove(mkByKey(table, key), TableRow.class);
    if (deleted.getDeletedCount() == 0)
      throw new ResourceNotFoundException("table %s has no row with key %s".formatted(table.name(), key));
  }

  /// The query for the table's row with `key`.
  private static Query mkByKey(Table table, String key) {
    return query(where(TableRow::tableId).is(table.id()))
        .addCriteria(where(TableRow::key).is(key));
  }

  /// Add the written top-level field names to the table's list, keeping first-seen order.
  private void addFields(Table table, Collection<String> names) {
    var byId = query(where(Table::id).is(table.id()));
    var update = new Update().addToSet(mkPath(Table::fields)).each(names.toArray());
    mongoTemplate.updateFirst(byId, update, Table.class);
  }

  /* Row reads */

  /// One page of a table's rows, newest first.
  ///
  /// @param rows Each row's data.
  /// @param total The rows in the table.
  public record RowPage(List<Document> rows, long total) {
  }

  /// The rows a read returns: by default when the caller gives no find limit, and at most.
  public enum RowCap {
    /// The agent's and the assistant's tools.
    TOOL(FIND_DEFAULT_LIMIT, FIND_MAX_LIMIT),
    /// Python in the sandbox, which reads whole tables.
    SANDBOX(SANDBOX_MAX_ROWS, SANDBOX_MAX_ROWS);

    final int defaultLimit;
    final int maxLimit;

    RowCap(int defaultLimit, int maxLimit) {
      this.defaultLimit = defaultLimit;
      this.maxLimit = maxLimit;
    }
  }

  /// The rows' data that match `filter`, ordered by `sort`, at most `limit` (default and cap from `cap`), holding only
  /// `fields` when given; filter, sort and fields name the fields of the data.
  public List<Document> findRows(Table table, Document filter, Document sort, List<String> fields,
      @Nullable Integer limit, RowCap cap) {
    checkFilter(filter);
    checkSort(sort);
    var max = Math.clamp(Objects.requireNonNullElse(limit, cap.defaultLimit), 1, cap.maxLimit);
    var stages = mkScopeStages(table);
    stages.add(_ -> new Document("$match", filter));
    if (!sort.isEmpty())
      stages.add(_ -> new Document("$sort", sort));
    stages.add(Aggregation.limit(max));
    // inclusion only: each value is 1, so a field name cannot carry an expression
    if (!fields.isEmpty()) {
      var projection = new Document();
      fields.forEach(field -> projection.append(field, 1));
      stages.add(_ -> new Document("$project", projection));
    }
    return doAggregate(stages);
  }

  /// The documents the caller's `stages` make of the table's rows' data, at most `cap`'s; stages name the fields of the
  /// data and are refused when [#checkPipeline] is.
  public List<Document> aggregateRows(Table table, List<Document> stages, RowCap cap) {
    checkPipeline(stages);
    var all = mkScopeStages(table);
    stages.forEach(stage -> all.add(_ -> stage));
    // last, so no caller stage can widen it
    all.add(Aggregation.limit(cap.maxLimit));
    return doAggregate(all);
  }

  /// The stages every table read starts with: the table's rows only, each replaced by its data.
  private static List<AggregationOperation> mkScopeStages(Table table) {
    var scope = where(mkPath(TableRow::tableId)).is(table.id());
    var stages = new ArrayList<AggregationOperation>();
    stages.add(Aggregation.match(scope));
    // the caller's field names then address the data directly
    stages.add(Aggregation.replaceRoot(mkPath(TableRow::data)));
    return stages;
  }

  /// Run `stages` over the row collection, capped at 5 seconds and in memory.
  private List<Document> doAggregate(List<AggregationOperation> stages) {
    // DENY, not the builder's DEFAULT (Mongo 6+ allows disk use): a stage past the memory limit fails, never spills
    var options = AggregationOptions.builder().maxTime(Duration.ofSeconds(5)).diskUse(DiskUse.DENY).build();
    var aggregation = Aggregation.newAggregation(stages).withOptions(options);
    var collection = mongoTemplate.getCollectionName(TableRow.class);
    return mongoTemplate.aggregate(aggregation, collection, Document.class).getMappedResults();
  }

  /// The JSON array of pipeline stages a tool gives as `param`; each stage must be an object.
  public static List<Document> parsePipelineJson(String json, String param) {
    if (json.isBlank())
      throw new ValidationException("%s is required: a JSON array of stages".formatted(param));
    // Document.parse reads objects only, so the array goes in as one field
    var wrapped = parseJson("{\"pipeline\": %s}".formatted(json), param, "a JSON array of stages");
    return switch (wrapped.get("pipeline")) {
      case List<?> list when list.stream().allMatch(Document.class::isInstance) -> list.stream()
          .map(Document.class::cast)
          .toList();
      case null, default -> throw new ValidationException("%s must be a JSON array of stage objects".formatted(param));
    };
  }

  /// The JSON object text a tool gives as `param` (a filter or a sort); null or blank is empty.
  public static Document parseQueryJson(@Nullable String json, String param) {
    if (json == null || json.isBlank())
      return new Document();
    return parseJson(json, param, "a JSON object");
  }

  /// `json` as a document; a parse error names `param` and `what` it should be.
  private static Document parseJson(String json, String param, String what) {
    try {
      return Document.parse(json);
    } catch (JsonParseException e) {
      throw new ValidationException("%s is not %s: %s".formatted(param, what, e.getMessage()));
    }
  }

  /// Refuse a stage that is not one key from [#STAGES], or an operator from [#BANNED_OPERATORS] at any depth.
  static void checkPipeline(List<Document> stages) {
    stages.forEach(stage -> {
      var name = stage.size() == 1 ? stage.keySet().iterator().next() : null;
      if (name == null || !STAGES.contains(name))
        throw new ValidationException("each stage is one of %s, not %s".formatted(STAGE_NAMES, stage.keySet()));
      forEachKey(stage, key -> {
        if (BANNED_OPERATORS.contains(key))
          throw new ValidationException("operator %s is not allowed in a pipeline".formatted(key));
      });
    });
  }

  /// Refuse a filter that uses an operator outside [#FILTER_OPERATORS], at any depth.
  static void checkFilter(Document filter) {
    forEachKey(filter, key -> {
      if (key.startsWith("$") && !FILTER_OPERATORS.contains(key))
        throw new ValidationException("filter operator %s is not allowed; use one of %s".formatted(key,
            FILTER_OPERATORS));
    });
  }

  /// Pass every key of the documents in `value` to `check`, at any depth, inside list items too.
  private static void forEachKey(@Nullable Object value, Consumer<String> check) {
    switch (value) {
      case Document document -> document.forEach((key, inner) -> {
        check.accept(key);
        forEachKey(inner, check);
      });
      case List<?> list -> list.forEach(item -> forEachKey(item, check));
      case null, default -> {
      }
    }
  }

  /// Refuse a sort that is not field names to 1 or -1.
  static void checkSort(Document sort) {
    sort.forEach((key, value) -> {
      if (key.startsWith("$") || !(value instanceof Integer direction && Math.abs(direction) == 1))
        throw new ValidationException("sort maps field names to 1 or -1, not %s: %s".formatted(key, value));
    });
  }

  /// Page `page` (from 0) of the table's rows, `pageSize` to a page.
  public RowPage pageRows(Table table, int page, int pageSize) {
    // a new Query per call: the tenant aspect adds its criteria to the Query it is given
    var byTable = where(TableRow::tableId).is(table.id());
    var total = mongoTemplate.count(query(byTable), TableRow.class);
    var pageQuery = query(byTable).with(Sort.by(Sort.Direction.DESC, mkPath(TableRow::id)))
        .skip((long) page * pageSize).limit(pageSize);
    var rows = mongoTemplate.find(pageQuery, TableRow.class).stream().map(TableRow::data).toList();
    return new RowPage(rows, total);
  }
}
