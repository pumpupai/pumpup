package pumpup.core.agent.tools;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.content.Media;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.validation.annotation.Validated;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import pumpup.common.Utils;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.sandbox.RunWorkspaceService.AttachArea;
import pumpup.core.ai.prompts.PromptService;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.hitl.EventIngestService.ChildStart;
import pumpup.core.hitl.HitlQueryService;
import pumpup.domain.project.*;
import pumpup.domain.common.Types;
import pumpup.domain.data.Table;
import pumpup.domain.data.TableService;
import pumpup.domain.data.TableService.RowCap;
import pumpup.domain.data.TableService.RowResult;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.ChecklistTick;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.RunTypes.ApprovalRecommendation;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.FieldBid;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.ProjectService.ScratchPadResult;
import pumpup.domain.common.AtomicPatch;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.ObjectStore;

/// The hosted agent's tool surface — every mutation is an event through [EventIngestService], so transition
/// legality, gate integrity and attachment refs are enforced domain-side and surface back as tool error text.
/// Passed per call via `.tools(tools)`; the run id, agent snapshot, workspace root and per-call state ride the
/// `ToolContext`, never model-supplied (the bean is a shared singleton). `@Validated` gates every Jakarta constraint
/// via the proxy.
@Validated
@Component
@RequiredArgsConstructor
public class RunAgentTools {

  public static final String CTX_RUN_ID = "runId";
  public static final String CTX_AGENT = "agent";
  public static final String CTX_PROJECT = "project";
  public static final String CTX_CALL_STATE = "callState";
  public static final String CTX_ROOT = "root";
  static final String READ_ATTACHMENT = "readAttachment";
  public static final String REQUEST_APPROVAL = "requestApproval";
  public static final String REQUEST_ELICITATION = "requestElicitation";

  private static final JsonMapper JSON = JsonMapper.shared();

  private final HitlQueryService hitlQueryService;
  private final EventIngestService eventIngestService;
  private final RunRepository runRepository;
  private final AgentRepository agentRepository;
  private final UploadRepository uploadRepository;
  private final ObjectStore objectStore;
  private final RunWorkspaceService workspaceService;
  private final ProjectService projectService;
  private final TableService tableService;

  /// One event as the model sees it — the same one-line summary the turn prompt renders, with its id for paging.
  public record EventRow(ObjectId id, Instant timestamp, Event.EventType type, Types.Actor source,
      @Nullable String transitionToLabel, String summary) {
  }

  /// What a mutating tool did: the recorded event, plus — when it transitioned — the target step's
  /// label and whether the run closed there.
  public record ActionResult(ObjectId eventId, @Nullable String stepLabel, boolean terminal) {
  }

  /// One run for `startRuns` to start, as the model gives it.
  ///
  /// @param files Workspace paths, relative or absolute; each becomes an input file of the new run.
  public record RunStart(@NotBlank String name, @Nullable String text, @Nullable Document data,
      @Nullable List<String> files) {
  }

  /// A run that `startRuns` started.
  public record StartedRun(ObjectId runId, String name) {
  }

  /// What `startRuns` did: the runs it started, and whether this run goes on or waits for them.
  public record StartedRuns(List<StartedRun> runs, String status) {
  }

  /// A gate is open: the run is WAITING and the turn ends on this result.
  public record GateOpened(ObjectId requestId, String status) {
  }

  /// Mutable state of one model call (= one framework tool loop), shared with the tools through the `ToolContext`:
  /// the parked flag (a gate opened, or a wait for runs), and the media `readAttachment` queued for the continuation
  /// call. Tool calls run sequentially.
  public static final class CallState {
    public boolean parked;
    public final List<Media> attachmentMedia = new ArrayList<>();
  }

  /// A constraint violation is a `RuntimeException`, so the framework hands its message back to the model.
  @Tool(name = "listRunEvents", description = AgentPrompts.LIST_RUN_EVENTS)
  public List<EventRow> listRunEvents(
      @ToolParam(required = false, description = AgentPrompts.LIST_RUN_EVENTS_AFTER_EVENT_ID) @Pattern(regexp = "[0-9a-f]{24}") @Nullable String afterEventId,
      @ToolParam(required = false, description = AgentPrompts.LIST_RUN_EVENTS_LIMIT) @Min(1) @Max(TableService.FIND_MAX_LIMIT) @Nullable Integer limit,
      ToolContext ctx) {
    var cursor = Utils.mapIfNonNull(afterEventId, ObjectId::new);
    int size = Objects.requireNonNullElse(limit, 50);
    var runId = getRunId(ctx);
    return hitlQueryService.findRunEvents(runId, cursor, size).stream()
        .map(e -> new EventRow(e.id(), e.timestamp(), e.eventType(), e.source(), e.transitionToLabel(),
            PromptService.mkPayloadSummary(e.payload())))
        .toList();
  }

  /// The principled run mutation — records an `action` event; patch/ticks/transition apply atomically with it.
  /// Working data rides as three flat params: a record would repeat `Document` → victools `$defs` → Gemini rejects.
  @Tool(name = "recordAction", description = AgentPrompts.RECORD_ACTION)
  public ActionResult recordAction(
      @ToolParam(description = AgentPrompts.RECORD_ACTION_DESCRIPTION) String description,
      @ToolParam(required = false, description = AgentPrompts.RECORD_ACTION_DATA_SET) @Nullable Document dataSet,
      @ToolParam(required = false, description = AgentPrompts.RECORD_ACTION_DATA_SET_ONCE) @Nullable Document dataSetOnce,
      @ToolParam(required = false, description = AgentPrompts.RECORD_ACTION_DATA_UNSET) @Nullable List<String> dataUnset,
      @ToolParam(required = false, description = AgentPrompts.RECORD_ACTION_CHECKLIST_TICKS) @Nullable List<ChecklistTick> checklistTicks,
      @ToolParam(required = false, description = AgentPrompts.TRANSITIONS_TO) @Pattern(regexp = ProjectTypes.STEP_ID_PATTERN) @Nullable String transitionsTo,
      ToolContext ctx) {
    var patch = mkPatch(dataSet, dataSetOnce, dataUnset);
    var payload = new Payload.Action(description, new Document(), new WorkingPatch(patch, List.of()),
        OutputPatch.empty(), Utils.orEmpty(checklistTicks));
    var event = runIngest(ctx, payload, transitionsTo);
    return mkActionResult(event, getAgent(ctx), transitionsTo);
  }

  /// Change the run's published output — one `action` event with an output patch. Files are published with
  /// `attachFiles`; a call that changes nothing is refused.
  @Tool(name = "publishOutput", description = AgentPrompts.PUBLISH_OUTPUT)
  public ObjectId publishOutput(
      @ToolParam(description = AgentPrompts.PUBLISH_OUTPUT_DESCRIPTION) String description,
      @ToolParam(required = false, description = AgentPrompts.PUBLISH_OUTPUT_TEXT) @Nullable String text,
      @ToolParam(required = false, description = AgentPrompts.PUBLISH_OUTPUT_DATA_SET) @Nullable Document dataSet,
      @ToolParam(required = false, description = AgentPrompts.PUBLISH_OUTPUT_DATA_SET_ONCE) @Nullable Document dataSetOnce,
      @ToolParam(required = false, description = AgentPrompts.PUBLISH_OUTPUT_DATA_UNSET) @Nullable List<String> dataUnset,
      @ToolParam(required = false, description = AgentPrompts.PUBLISH_OUTPUT_REMOVE_FILES) @Nullable List<String> removeFiles,
      ToolContext ctx) {
    if (text == null && dataSet == null && dataSetOnce == null && dataUnset == null && removeFiles == null)
      throw new IllegalArgumentException("nothing to publish: pass text, data or removeFiles");
    var patch = mkPatch(dataSet, dataSetOnce, dataUnset);
    var removed = Utils.orEmpty(removeFiles);
    var payload = new Payload.Action(description, new Document(), WorkingPatch.empty(),
        new OutputPatch(patch, List.of(), removed, text), List.of());
    var event = runIngest(ctx, payload, null);
    // now, not next turn: a removed file leaves output/ before the next tool call
    if (!removed.isEmpty()) {
      var run = runRepository.findByIdThrow(getRunId(ctx));
      workspaceService.syncRunFiles(run);
    }
    return event.id();
  }

  /// The model's three flat data params as one patch; an omitted one is empty.
  private static MetadataPatch mkPatch(@Nullable Document set, @Nullable Document setOnce,
      @Nullable List<String> unset) {
    return new MetadataPatch(Utils.orEmpty(set), Utils.orEmpty(setOnce), Utils.orEmpty(unset));
  }

  /// Change the project's scratch pad in one atomic write; refused once the run is parked.
  /// Six flat params, like recordAction's data: a record would repeat `Document` → victools `$defs` → Gemini rejects.
  @Tool(name = "updateScratchPad", description = AgentPrompts.UPDATE_SCRATCH_PAD)
  public ScratchPadResult updateScratchPad(
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_SET) @Nullable Document set,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_SET_ONCE) @Nullable Document setOnce,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_UNSET) @Nullable List<String> unset,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_INC) @Nullable Document inc,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_APPEND) @Nullable Document append,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_ADD_TO_SET) @Nullable Document addToSet,
      ToolContext ctx) {
    checkNotParked(ctx);
    var patch = mkAtomicPatch(set, setOnce, unset, inc, append, addToSet);
    return projectService.patchScratchPad(getProject(ctx).id(), patch);
  }

  /// The model's six flat scratch pad params as one patch; an omitted one is empty.
  private static AtomicPatch mkAtomicPatch(@Nullable Document set, @Nullable Document setOnce,
      @Nullable List<String> unset, @Nullable Document inc, @Nullable Document append, @Nullable Document addToSet) {
    return new AtomicPatch(Utils.orEmpty(set), Utils.orEmpty(setOnce), Utils.orEmpty(unset), Utils.orEmpty(inc),
        Utils.orEmpty(append), Utils.orEmpty(addToSet));
  }

  /* Tables */

  /// Add a row to one of the project's tables; a row with its key is refused.
  @Tool(name = "insertRow", description = AgentPrompts.INSERT_ROW)
  public Document insertRow(
      @ToolParam(description = AgentPrompts.TABLE) String table,
      @ToolParam(description = AgentPrompts.ROW_DATA) Document data,
      ToolContext ctx) {
    checkNotParked(ctx);
    var found = findTable(ctx, table);
    tableService.insertRows(found, List.of(data));
    return data;
  }

  /// Add a row, or replace the data of the row with its key.
  @Tool(name = "upsertRow", description = AgentPrompts.UPSERT_ROW)
  public Document upsertRow(
      @ToolParam(description = AgentPrompts.TABLE) String table,
      @ToolParam(description = AgentPrompts.ROW_DATA) Document data,
      ToolContext ctx) {
    checkNotParked(ctx);
    var found = findTable(ctx, table);
    tableService.upsertRows(found, List.of(data));
    return data;
  }

  /// Change fields of one row in one atomic write; the scratch pad's six operations, on the row's data.
  @Tool(name = "updateRow", description = AgentPrompts.UPDATE_ROW)
  public RowResult updateRow(
      @ToolParam(description = AgentPrompts.TABLE) String table,
      @ToolParam(description = AgentPrompts.ROW_KEY) String key,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_SET) @Nullable Document set,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_SET_ONCE) @Nullable Document setOnce,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_UNSET) @Nullable List<String> unset,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_INC) @Nullable Document inc,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_APPEND) @Nullable Document append,
      @ToolParam(required = false, description = AgentPrompts.UPDATE_SCRATCH_PAD_ADD_TO_SET) @Nullable Document addToSet,
      ToolContext ctx) {
    checkNotParked(ctx);
    var found = findTable(ctx, table);
    var patch = mkAtomicPatch(set, setOnce, unset, inc, append, addToSet);
    return tableService.updateRow(found, key, patch);
  }

  /// Delete one row by its key; returns the key.
  @Tool(name = "deleteRow", description = AgentPrompts.DELETE_ROW)
  public String deleteRow(
      @ToolParam(description = AgentPrompts.TABLE) String table,
      @ToolParam(description = AgentPrompts.ROW_KEY) String key,
      ToolContext ctx) {
    checkNotParked(ctx);
    var found = findTable(ctx, table);
    tableService.deleteRow(found, key);
    return key;
  }

  /// The data of the rows that match a filter, sorted and limited, whole or only the named fields, saved to a result
  /// file: whole when short, else a preview.
  @Tool(name = "findRows", description = AgentPrompts.FIND_ROWS)
  public ToolResults.Saved findRows(
      @ToolParam(description = AgentPrompts.TABLE) String table,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_FILTER) @Nullable String filter,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_SORT) @Nullable String sort,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_FIELDS) @Nullable List<String> fields,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_LIMIT) @Min(1) @Max(TableService.FIND_MAX_LIMIT) @Nullable Integer limit,
      ToolContext ctx) {
    var found = findTable(ctx, table);
    var filterDoc = TableService.parseQueryJson(filter, "filter");
    var sortDoc = TableService.parseQueryJson(sort, "sort");
    var fieldList = Utils.orEmpty(fields);
    var rows = tableService.findRows(found, filterDoc, sortDoc, fieldList, limit, RowCap.TOOL);
    JsonNode json = JSON.valueToTree(rows);
    return ToolResults.save(getRoot(ctx), "findRows", json);
  }

  /// The documents an aggregation pipeline makes of a table's rows, saved to a result file: whole when short, else a
  /// preview.
  @Tool(name = "aggregateRows", description = AgentPrompts.AGGREGATE_ROWS)
  public ToolResults.Saved aggregateRows(
      @ToolParam(description = AgentPrompts.TABLE) String table,
      @ToolParam(description = AgentPrompts.AGGREGATE_ROWS_PIPELINE) String pipeline,
      ToolContext ctx) {
    var found = findTable(ctx, table);
    var stages = TableService.parsePipelineJson(pipeline, "pipeline");
    var rows = tableService.aggregateRows(found, stages, RowCap.TOOL);
    JsonNode json = JSON.valueToTree(rows);
    return ToolResults.save(getRoot(ctx), "aggregateRows", json);
  }

  /// The project's table the model names; an unknown name goes back to the model as a 404 message.
  private Table findTable(ToolContext ctx, String table) {
    return tableService.findTable(getProject(ctx).id(), table);
  }

  /// Timeline annotation — no state or metadata side effects; `notifyMembers` also sends it to the project's members.
  @Tool(name = "addNote", description = AgentPrompts.ADD_NOTE)
  public ObjectId addNote(
      @ToolParam(description = AgentPrompts.ADD_NOTE_MESSAGE) String message,
      @ToolParam(description = AgentPrompts.ADD_NOTE_NOTIFY) boolean notifyMembers,
      ToolContext ctx) {
    return runIngest(ctx, new Payload.Note(message, notifyMembers), null).id();
  }

  /// Business-process exception — an `exception` event; a FAILED-group terminal target closes the run.
  @Tool(name = "reportException", description = AgentPrompts.REPORT_EXCEPTION)
  public ActionResult reportException(
      @ToolParam(description = AgentPrompts.REPORT_EXCEPTION_MESSAGE) String message,
      @ToolParam(required = false, description = AgentPrompts.REPORT_EXCEPTION_DETAIL) @Nullable Document detail,
      @ToolParam(required = false, description = AgentPrompts.TRANSITIONS_TO) @Pattern(regexp = ProjectTypes.STEP_ID_PATTERN) @Nullable String transitionsTo,
      ToolContext ctx) {
    var payload = new Payload.ExceptionRaised(message, Utils.orEmpty(detail));
    var event = runIngest(ctx, payload, transitionsTo);
    return mkActionResult(event, getAgent(ctx), transitionsTo);
  }

  /// Opens the approval gate and marks the turn's gate flag — the framework ends the turn on this result.
  @Tool(name = REQUEST_APPROVAL, returnDirect = true, description = AgentPrompts.REQUEST_APPROVAL)
  public GateOpened requestApproval(
      @ToolParam(description = AgentPrompts.REQUEST_APPROVAL_SUMMARY) String summary,
      @ToolParam(required = false, description = AgentPrompts.KEY_VALUE_CONTEXT) @Nullable Map<String, String> keyValueContext,
      @ToolParam(required = false, description = AgentPrompts.REQUEST_APPROVAL_RECOMMENDATION) @Nullable ApprovalRecommendation recommendation,
      @ToolParam(required = false, description = AgentPrompts.ATTACHMENTS) @Nullable List<String> attachments,
      ToolContext ctx) {
    var payload = new Payload.ApprovalRequested(summary, Utils.orEmpty(keyValueContext),
        findAttachmentIds(ctx, attachments), recommendation);
    return runOpenGate(ctx, payload);
  }

  /// Opens the elicitation gate and marks the turn's gate flag — the framework ends the turn on this result.
  @Tool(name = REQUEST_ELICITATION, returnDirect = true, description = AgentPrompts.REQUEST_ELICITATION)
  public GateOpened requestElicitation(
      @ToolParam(description = AgentPrompts.REQUEST_ELICITATION_SUMMARY) String summary,
      @ToolParam(description = AgentPrompts.REQUEST_ELICITATION_FIELDS) @NotEmpty List<Field> fields,
      @ToolParam(required = false, description = AgentPrompts.KEY_VALUE_CONTEXT) @Nullable Map<String, String> keyValueContext,
      @ToolParam(required = false, description = AgentPrompts.REQUEST_ELICITATION_RECOMMENDATION) @Nullable List<FieldBid> recommendation,
      @ToolParam(required = false, description = AgentPrompts.ATTACHMENTS) @Nullable List<String> attachments,
      ToolContext ctx) {
    var bids = Utils.orEmpty(recommendation);
    checkBidFieldIds(fields, bids);
    var payload = new Payload.ElicitationRequested(summary, Utils.orEmpty(keyValueContext),
        findAttachmentIds(ctx, attachments), fields, bids);
    return runOpenGate(ctx, payload);
  }

  /// Open the request through ingest, then set the parked flag so later calls in a mixed round refuse.
  private GateOpened runOpenGate(ToolContext ctx, Payload request) {
    checkNotParked(ctx);
    var event = eventIngestService.openRequest(getAgent(ctx), getRunId(ctx), request);
    getCallState(ctx).parked = true;
    return new GateOpened(event.id(), "run is WAITING — the turn ends here; the response resumes you");
  }

  /// Read PDFs/images natively, all or nothing, as media on the next user message (returnDirect ends the tool loop;
  /// media never rides a tool response).
  @Tool(name = READ_ATTACHMENT, returnDirect = true, description = AgentPrompts.READ_ATTACHMENT)
  public String readAttachment(
      @ToolParam(description = AgentPrompts.READ_ATTACHMENT_PATHS) @Size(min = 1, max = 15) List<String> paths,
      ToolContext ctx) {
    // one run load for the whole call, not one per path
    var run = runRepository.findByIdThrow(getRunId(ctx));
    var files = findReadableFiles(ctx, run);
    // each path as a store media part; a bad path throws before any is queued
    var media = paths.stream().map(p -> mkMedia(run, files, p)).toList();
    getCallState(ctx).attachmentMedia.addAll(media);
    return media.stream()
        .map(m -> "attaching %s as a %s part on your next message".formatted(m.getName(), m.getMimeType()))
        .collect(Collectors.joining("\n"));
  }

  /// The files `readAttachment` reads, by workspace path: the files of `run`, those of the turn's agent and project
  /// snapshots, and the run's copies of the files of the runs it waited for.
  private Map<String, Attachment> findReadableFiles(ToolContext ctx, Run run) {
    var files = new HashMap<>(RunWorkspaceService.mkRunFilesByPath(run));
    files.putAll(RunWorkspaceService.mkFilesByPath(RunWorkspaceService.AGENT_DIR, getAgent(ctx).files()));
    files.putAll(RunWorkspaceService.mkFilesByPath(RunWorkspaceService.PROJECT_DIR, getProject(ctx).files()));
    run.childOutputs().forEach(c -> files.putAll(
        RunWorkspaceService.mkFilesByPath(RunWorkspaceService.getChildDir(c.runId()), c.output().files())));
    return files;
  }

  /// The file of `files` at `given` (a relative or absolute path) as a store media part; refuses a non-native type.
  private Media mkMedia(Run run, Map<String, Attachment> files, String given) {
    var path = workspaceService.mkWorkspacePath(run, given);
    var entry = findFile(files, path);
    var upload = uploadRepository.findByIdThrow(entry.uploadId());
    if (!isNativeMedia(upload.contentType()))
      throw new IllegalArgumentException(
          "%s is %s — only PDF and images read natively; use Read (text files directly, office documents via extracted/%s.txt)"
              .formatted(path, upload.contentType(), path));
    // persisted as a pointer: if this upload is later released + swept, every replay 404s (known gap, hosted-agent.md)
    return objectStore.resolveMedia(upload.objectKey(), upload.contentType(), null, path);
  }

  /// The file at `path` in `files`; throws when there is none.
  private static Attachment findFile(Map<String, Attachment> files, String path) {
    return Optional.ofNullable(files.get(path)).orElseThrow(
        () -> new IllegalArgumentException("no file %s — find it with ListDirectory".formatted(path)));
  }

  /// Gemini reads PDFs and images from a store media part; everything else goes through `extracted/`.
  /// `image/gif` is allowlisted but not a Gemini image type — nobody uploads one; not worth the branch.
  private static boolean isNativeMedia(String contentType) {
    return contentType.equals("application/pdf") || contentType.startsWith("image/");
  }

  /// Put workspace files in the run's working or output files at once, all or nothing, and with `publish` on the
  /// project's Results page too; returns their paths on the run.
  @Tool(name = "attachFiles", description = AgentPrompts.ATTACH_FILES)
  public List<String> attachFiles(
      @ToolParam(description = AgentPrompts.ATTACH_FILES_PATHS) @Size(min = 1, max = 30) List<String> paths,
      @ToolParam(description = AgentPrompts.ATTACH_FILES_AREA) AttachArea area,
      @ToolParam(required = false, description = AgentPrompts.ATTACH_FILES_REPLACE) @Nullable Boolean replace,
      @ToolParam(required = false, description = AgentPrompts.PUBLISH) @Nullable Boolean publish,
      ToolContext ctx) {
    checkNotParked(ctx);
    var run = runRepository.findByIdThrow(getRunId(ctx));
    var attached = workspaceService.attach(getAgent(ctx), run, paths, area, Boolean.TRUE.equals(replace));
    if (Boolean.TRUE.equals(publish))
      workspaceService.publishResults(getAgent(ctx), run, attached);
    return attached.stream().map(a -> "%s/%s".formatted(area.dir, a.label())).toList();
  }

  /// Start one run of another agent of this run's project per entry of `runs`, as children of this run. The result
  /// is the new runs' ids, never their output; with `wait`, this run parks until the runs end per the strategy.
  @Tool(name = "startRuns", description = AgentPrompts.START_RUNS)
  public StartedRuns startRuns(
      @ToolParam(description = AgentPrompts.START_RUNS_AGENT) @NotBlank String agent,
      @ToolParam(description = AgentPrompts.START_RUNS_RUNS) @NotEmpty List<@Valid RunStart> runs,
      @ToolParam(required = false, description = AgentPrompts.START_RUNS_WAIT) Run.@Nullable JoinStrategy wait,
      ToolContext ctx) {
    checkNotParked(ctx);
    var caller = runRepository.findByIdThrow(getRunId(ctx));
    var target = agentRepository.findByProjectId(caller.projectId()).stream()
        .filter(p -> p.name().equalsIgnoreCase(agent.trim())).findFirst()
        .orElseThrow(() -> new IllegalArgumentException(
            "no agent named %s in this project — see Other agents in this project".formatted(agent)));
    // every file is stored before the first run starts, so a bad path starts nothing (the uploads it strands are
    // swept)
    var starts = runs.stream().map(r -> prepareChildStart(caller, r)).toList();
    var children = eventIngestService.startChildRuns(getAgent(ctx), caller, target, starts, wait);
    var started = children.stream().map(c -> new StartedRun(c.id(), c.name())).toList();
    // not returnDirect, which is fixed per tool: a call without wait goes on, so the flag refuses later calls instead
    var status = switch (wait) {
      case null -> "the runs go on by themselves; continue your own work";
      case Run.JoinStrategy s -> {
        getCallState(ctx).parked = true;
        yield "the run waits for these runs (%s); end your turn — results arrive as an event on your next turn"
            .formatted(s);
      }
    };
    return new StartedRuns(started, status);
  }

  /// The model's run entry as a child start; its workspace files are stored as the input files.
  private ChildStart prepareChildStart(Run caller, RunStart start) {
    var paths = Utils.orEmpty(start.files());
    var files = workspaceService.storeInputFiles(caller, paths);
    var data = Utils.orEmpty(start.data());
    var input = new RunData(data, files, Objects.requireNonNullElse(start.text(), ""));
    return new ChildStart(start.name(), input);
  }

  /// One generic ingest under the loop's run + agent context, sourced AGENT — refused once the run is parked.
  private Event runIngest(ToolContext ctx, Payload payload, @Nullable String transitionsTo) {
    checkNotParked(ctx);
    return eventIngestService.ingest(getAgent(ctx), getRunId(ctx), Types.Actor.AGENT, payload, transitionsTo);
  }

  /// Refuse when this turn already parked the run (a gate, or a wait for runs) — reachable in a mixed parallel
  /// round, where returnDirect doesn't fire, and after a waiting `startRuns`, which is not returnDirect.
  private static void checkNotParked(ToolContext ctx) {
    if (getCallState(ctx).parked)
      throw new IllegalStateException(
          "the run is parked (a gate is open, or it waits for runs) — no further tools; end your turn");
  }

  /// Every recommendation bid must target a declared field.
  private static void checkBidFieldIds(List<Field> fields, List<FieldBid> bids) {
    var ids = fields.stream().map(Field::id).collect(Collectors.toSet());
    var bad = bids.stream().map(FieldBid::fieldId).filter(id -> !ids.contains(id)).toList();
    if (!bad.isEmpty())
      throw new IllegalArgumentException("recommendation fieldIds not in the declared fields: %s".formatted(bad));
  }

  /// Result for a mutating tool: the event id plus the transition target's label / terminality, if any.
  private static ActionResult mkActionResult(Event event, Agent agent, @Nullable String transitionsTo) {
    var target = Utils.mapIfNonNull(transitionsTo, id -> agent.steps().stepOf(id));
    return new ActionResult(event.id(), Utils.mapIfNonNull(target, ProjectTypes.Step::label),
        target != null && target.terminal());
  }

  /// The upload ids of the run files at `paths` (relative or absolute), in that order; empty when the model sent
  /// none. Throws on a path with no file.
  private List<ObjectId> findAttachmentIds(ToolContext ctx, @Nullable List<String> paths) {
    var given = Utils.orEmpty(paths);
    return switch (given.isEmpty()) {
      // the common case: no Mongo call
      case true -> List.of();
      case false -> {
        // one run load for the whole call, not one per path
        var run = runRepository.findByIdThrow(getRunId(ctx));
        var byPath = RunWorkspaceService.mkRunFilesByPath(run);
        yield given.stream()
            .map(p -> workspaceService.mkWorkspacePath(run, p))
            .map(p -> findFile(byPath, p))
            .map(Types.Attachment::uploadId)
            .toList();
      }
    };
  }

  /// The loop-supplied run id, from the turn's tool context.
  private static ObjectId getRunId(ToolContext ctx) {
    return (ObjectId) Objects.requireNonNull(ctx.getContext().get(CTX_RUN_ID), "runId missing from tool context");
  }

  /// The loop's agent snapshot, from the turn's tool context.
  private static Agent getAgent(ToolContext ctx) {
    return (Agent) Objects.requireNonNull(ctx.getContext().get(CTX_AGENT),
        "agent missing from tool context");
  }

  /// The loop's project snapshot, from the turn's tool context.
  private static Project getProject(ToolContext ctx) {
    return (Project) Objects.requireNonNull(ctx.getContext().get(CTX_PROJECT), "project missing from tool context");
  }

  /// The run's workspace root, absolute and normalised, from the turn's tool context.
  private static Path getRoot(ToolContext ctx) {
    return (Path) Objects.requireNonNull(ctx.getContext().get(CTX_ROOT), "root missing from tool context");
  }

  /// The call's mutable state, from its tool context.
  private static CallState getCallState(ToolContext ctx) {
    return (CallState) Objects.requireNonNull(ctx.getContext().get(CTX_CALL_STATE),
        "call state missing from tool context");
  }
}
