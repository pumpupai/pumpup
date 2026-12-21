package pumpup.core.assistant;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import gg.jte.generated.precompiled.Templates;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import pumpup.common.Utils;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.common.services.DtoValidator;
import pumpup.core.agent.RunTranscriptService;
import pumpup.core.agent.tools.AgentPrompts;
import pumpup.core.hitl.AuthoringService;
import pumpup.core.hitl.AuthoringService.TextFile;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.hitl.HitlQueryService;
import pumpup.core.hitl.HumanInputService;
import pumpup.core.hitl.RunLoopService;
import pumpup.core.upload.UploadService;
import pumpup.core.upload.UploadService.ResolvedUpload;
import pumpup.domain.common.Types;
import pumpup.domain.data.TableService;
import pumpup.domain.data.TableService.RowCap;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Event;
import pumpup.domain.run.HitlSearchService;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.infra.auth.AuthUtils;
import pumpup.core.assistant.AssistantTypes.CancelRunsResponse;
import pumpup.core.assistant.AssistantTypes.CreateRunRequest;
import pumpup.core.assistant.AssistantTypes.RequestDetailResponse;
import pumpup.core.assistant.AssistantTypes.RunDataDto;
import pumpup.core.assistant.AssistantTypes.RunDetailResponse;
import pumpup.core.assistant.AssistantTypes.RunEventsResponse;
import pumpup.core.assistant.AssistantTypes.RunFile;
import pumpup.core.assistant.AssistantTypes.RunListResponse;
import pumpup.core.assistant.AssistantTypes.RunResponse;
import pumpup.core.assistant.AssistantTypes.RunSummary;
import pumpup.core.assistant.AssistantTypes.SkippedRun;
import pumpup.core.assistant.AssistantTypes.WorkingDataDto;

/// The assistant's run tools: start, read and cancel the runs of the chat's project
/// ([ProjectBuildTools#CTX_PROJECT]), and answer
/// their requests; an agent, run or request outside it is refused.
@Component
@RequiredArgsConstructor
public class ProjectRunTools {

  /// The most output text a run list row carries.
  private static final int OUTPUT_TEXT_LIMIT = 500;

  private final RunRepository runRepository;
  private final AgentRepository agentRepository;
  private final AuthoringService authoringService;
  private final EventIngestService eventIngestService;
  private final HumanInputService humanInputService;
  private final RunLoopService runLoopService;
  private final DtoValidator dtoValidator;
  private final HitlQueryService hitlQueryService;
  private final HitlSearchService hitlSearchService;
  private final UploadService uploadService;
  private final AssistantMapper assistantDtoMapper;
  private final RunTranscriptService runTranscriptService;
  private final Templates templates;
  private final ProjectBuildTools buildTools;
  private final TableService tableService;

  /* Tools */

  /// Start a run of one of the project's agents with its input.
  @Tool(name = "startRun", description = AssistantPrompts.START_RUN)
  public RunResponse startRun(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String agentId,
      @ToolParam(description = AssistantPrompts.START_RUN_NAME) String name,
      @ToolParam(required = false, description = AssistantPrompts.START_RUN_DATA) @Nullable Map<String, Object> data,
      @ToolParam(required = false, description = AssistantPrompts.START_RUN_TEXT) @Nullable String text,
      @ToolParam(required = false, description = AssistantPrompts.START_RUN_FILES) @Nullable List<TextFile> files,
      ToolContext ctx) {
    var project = ProjectBuildTools.getChatProject(ctx);
    var agent = agentRepository.findByIdThrow(new ObjectId(agentId));
    // the framework hands the message back to the model
    if (!agent.projectId().equals(project.id()))
      throw new IllegalArgumentException("This chat can only start runs of project %s".formatted(project.name()));
    var files1 = Utils.orEmpty(files);
    var request = new CreateRunRequest(name, data, text, files1);
    return createRun(agent, request);
  }

  /// List the project's runs with the shared filters, one slim row each.
  @Tool(name = "listRuns", description = AssistantPrompts.LIST_RUNS)
  public RunListResponse listRuns(
      @ToolParam(required = false, description = AssistantPrompts.LIST_RUNS_AGENT_ID) @Nullable String agentId,
      @ToolParam(required = false, description = AssistantPrompts.LIST_RUNS_STATUS) Run.@Nullable Status status,
      @ToolParam(required = false, description = AssistantPrompts.LIST_RUNS_NAME) @Nullable String name,
      @ToolParam(required = false, description = AssistantPrompts.LIST_RUNS_PARENT_RUN_ID) @Nullable String parentRunId,
      ToolContext ctx) {
    var project = ProjectBuildTools.getChatProject(ctx);
    var parsedAgentId = Utils.mapIfNonNull(agentId, ObjectId::new);
    var parsedParentRunId = Utils.mapIfNonNull(parentRunId, ObjectId::new);
    return findRuns(project.id(), parsedAgentId, status, name, parsedParentRunId);
  }

  /// Get one run of the project plus its open HITL requests; the working area only when asked.
  @Tool(name = "getRun", description = AssistantPrompts.GET_RUN)
  public RunDetailResponse getRun(
      @ToolParam(description = AssistantPrompts.RUN_ID) String id,
      @ToolParam(required = false, description = AssistantPrompts.GET_RUN_INCLUDE_WORKING) @Nullable Boolean includeWorking,
      ToolContext ctx) {
    var run = loadRun(ctx, id);
    return loadRunDetail(run.id(), Boolean.TRUE.equals(includeWorking));
  }

  /// Read one run's ascending event tail, a page at a time.
  @Tool(name = "listRunEvents", description = AssistantPrompts.LIST_RUN_EVENTS)
  public RunEventsResponse listRunEvents(
      @ToolParam(description = AssistantPrompts.RUN_ID) String id,
      @ToolParam(required = false, description = AssistantPrompts.LIST_RUN_EVENTS_CURSOR) @Nullable String cursor,
      @ToolParam(required = false, description = AssistantPrompts.LIST_RUN_EVENTS_LIMIT) @Nullable Integer limit,
      ToolContext ctx) {
    var run = loadRun(ctx, id);
    var parsedCursor = Utils.mapIfNonNull(cursor, ObjectId::new);
    var pageSize = switch (limit) {
      case null -> 50;
      case Integer value when value >= 1 && value <= 200 -> value;
      default -> throw new ValidationException("limit must be between 1 and 200");
    };
    var found = hitlQueryService.findRunEvents(run.id(), parsedCursor, pageSize);
    var items = found.stream().map(assistantDtoMapper::toEventRow).toList();
    var nextCursor = found.isEmpty() ? parsedCursor : found.getLast().id();
    return new RunEventsResponse(items, nextCursor);
  }

  /// The data of the rows of one of the project's tables that match a filter, sorted and limited, whole or only the
  /// named
  /// fields.
  @Tool(name = "findTableRows", description = AssistantPrompts.FIND_TABLE_ROWS)
  public List<Document> findTableRows(
      @ToolParam(description = AssistantPrompts.TABLE_ID) String tableId,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_FILTER) @Nullable String filter,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_SORT) @Nullable String sort,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_FIELDS) @Nullable List<String> fields,
      @ToolParam(required = false, description = AgentPrompts.FIND_ROWS_LIMIT) @Nullable Integer limit,
      ToolContext ctx) {
    var table = buildTools.loadTable(ctx, tableId);
    var filterDoc = TableService.parseQueryJson(filter, "filter");
    var sortDoc = TableService.parseQueryJson(sort, "sort");
    var fieldList = Utils.orEmpty(fields);
    return tableService.findRows(table, filterDoc, sortDoc, fieldList, limit, RowCap.TOOL);
  }

  /// The documents an aggregation pipeline makes of the rows of one of the project's tables.
  @Tool(name = "aggregateTableRows", description = AssistantPrompts.AGGREGATE_TABLE_ROWS)
  public List<Document> aggregateTableRows(
      @ToolParam(description = AssistantPrompts.TABLE_ID) String tableId,
      @ToolParam(description = AgentPrompts.AGGREGATE_ROWS_PIPELINE) String pipeline,
      ToolContext ctx) {
    var table = buildTools.loadTable(ctx, tableId);
    var stages = TableService.parsePipelineJson(pipeline, "pipeline");
    return tableService.aggregateRows(table, stages, RowCap.TOOL);
  }

  /// Render one run's agent transcript: an index of its turns, then the messages of the one asked for.
  @Tool(name = "readRunTranscript", description = AssistantPrompts.READ_RUN_TRANSCRIPT)
  public String readRunTranscript(
      @ToolParam(description = AssistantPrompts.RUN_ID) String id,
      @ToolParam(description = AssistantPrompts.READ_RUN_TRANSCRIPT_TURN) int turn,
      ToolContext ctx) {
    // first: the session store is not tenant-scoped, so the project check guards it
    var run = loadRun(ctx, id);
    var turns = runTranscriptService.readTurns(run.id());
    // a run with no turns yet still takes turn 1, and renders that it has none
    var last = Math.max(1, turns.size());
    if (turn < 1 || turn > last)
      throw new ValidationException("turn must be between 1 and %d".formatted(last));
    return templates.promptsChatConvertorsTranscript(run, turns, turn).render();
  }

  /// Cancel the project's runs among `runIds`; an id that is missing or of another project is skipped with why.
  @Tool(name = "cancelRuns", description = AssistantPrompts.CANCEL_RUNS)
  public CancelRunsResponse cancelRuns(
      @ToolParam(description = AssistantPrompts.CANCEL_RUNS_IDS) List<String> runIds,
      @ToolParam(required = false, description = AssistantPrompts.CANCEL_RUNS_REASON) @Nullable String reason,
      ToolContext ctx) {
    // a malformed id refuses the whole call before any cancel
    if (!runIds.stream().allMatch(ObjectId::isValid))
      throw new IllegalArgumentException("Every runId must be a run id; nothing was cancelled");
    var project = ProjectBuildTools.getChatProject(ctx);
    var cancelled = new ArrayList<RunSummary>();
    var skipped = new ArrayList<SkippedRun>();
    for (var id : runIds) {
      // each id is cancelled on its own; a skip never stops the rest
      switch (runRepository.findById(new ObjectId(id)).orElse(null)) {
        case null -> skipped.add(new SkippedRun(id, "no such run"));
        case Run run when !run.projectId().equals(project.id()) ->
          skipped.add(new SkippedRun(id, "not a run of project %s".formatted(project.name())));
        case Run run -> {
          var stopped = runLoopService.cancelRun(run.id(), reason);
          cancelled.add(mkRunSummary(stopped));
        }
      }
    }
    return new CancelRunsResponse(cancelled, skipped);
  }

  /// Get one request of the project in full, with whether it still waits on an answer and the files it refers to.
  @Tool(name = "getRequest", description = AssistantPrompts.GET_REQUEST)
  public RequestDetailResponse getRequest(
      @ToolParam(description = AssistantPrompts.REQUEST_ID) String requestId,
      ToolContext ctx) {
    var request = loadRequest(ctx, requestId);
    var pending = hitlQueryService.isPending(request);
    var run = runRepository.findByIdThrow(request.runId());
    var files = mkRequestFiles(request, run);
    var row = assistantDtoMapper.toEventRow(request);
    return new RequestDetailResponse(row, pending, files);
  }

  /// The files a request refers to, named from the run's files in any area; a ref the run no longer holds
  /// is left out.
  private List<RunFile> mkRequestFiles(Event request, Run run) {
    var refs = request.requestAttachments();
    var held = Stream.of(run.output().files(), run.input().files(), run.working().files())
        .flatMap(List::stream)
        .filter(file -> refs.contains(file.uploadId()))
        .toList();
    var uploadIds = held.stream().map(Types.Attachment::uploadId).toList();
    var resolved = uploadService.resolveAll(uploadIds);
    return mkRunFiles(held, resolved);
  }

  /// Record the sender's decision on an approval request of the project; the agent resumes.
  @Tool(name = "decideApproval", description = AssistantPrompts.DECIDE_APPROVAL)
  public RunDetailResponse decideApproval(
      @ToolParam(description = AssistantPrompts.REQUEST_ID) String requestId,
      @ToolParam(description = AssistantPrompts.DECIDE_APPROVAL_OUTCOME) Outcome outcome,
      ToolContext ctx) {
    var request = loadRequest(ctx, requestId);
    var deciderId = AuthUtils.getPrincipal().userId();
    var response = humanInputService.recordApprovalResponse(request.id(), outcome, null, deciderId);
    return loadRunDetail(response.runId(), false);
  }

  /// Record the sender's answers to an information request of the project; the agent resumes.
  @Tool(name = "provideInfo", description = AssistantPrompts.PROVIDE_INFO)
  public RunDetailResponse provideInfo(
      @ToolParam(description = AssistantPrompts.REQUEST_ID) String requestId,
      @ToolParam(description = AssistantPrompts.PROVIDE_INFO_ANSWERS) Map<String, Object> answers,
      ToolContext ctx) {
    var request = loadRequest(ctx, requestId);
    var deciderId = AuthUtils.getPrincipal().userId();
    var response = humanInputService.recordInfoResponse(request.id(), answers, null, deciderId);
    return loadRunDetail(response.runId(), false);
  }

  /// Close an information request of the project unanswered, as the sender; the run stays on its step.
  @Tool(name = "declineInfo", description = AssistantPrompts.DECLINE_INFO)
  public RunDetailResponse declineInfo(
      @ToolParam(description = AssistantPrompts.REQUEST_ID) String requestId,
      @ToolParam(required = false, description = AssistantPrompts.DECLINE_INFO_NOTE) @Nullable String note,
      ToolContext ctx) {
    var request = loadRequest(ctx, requestId);
    var deciderId = AuthUtils.getPrincipal().userId();
    var response = humanInputService.recordInfoDecline(request.id(), note, deciderId);
    return loadRunDetail(response.runId(), false);
  }

  /// The run `id` names; refused when it is not in the chat's project.
  private Run loadRun(ToolContext ctx, String id) {
    var run = runRepository.findByIdThrow(new ObjectId(id));
    requireChatProject(ctx, run.projectId());
    return run;
  }

  /// The request event `id` names; refused when it is not in the chat's project.
  private Event loadRequest(ToolContext ctx, String id) {
    var request = hitlQueryService.loadRequest(new ObjectId(id));
    requireChatProject(ctx, request.projectId());
    return request;
  }

  /// Refuse a `projectId` that is not the chat's project.
  private static void requireChatProject(ToolContext ctx, ObjectId projectId) {
    var project = ProjectBuildTools.getChatProject(ctx);
    // the framework hands the message back to the model
    if (!projectId.equals(project.id()))
      throw new IllegalArgumentException("This chat can only use the runs of project %s".formatted(project.name()));
  }

  /* Run start */

  /// Validate the request, then create a manual run on the agent with its input; its `run_created` event starts
  /// the agent loop.
  private RunResponse createRun(Agent agent, CreateRunRequest request) {
    dtoValidator.validate(request);
    var data = assistantDtoMapper.toDocument(request.data());
    var text = Objects.requireNonNullElse(request.text(), "");
    var stored = authoringService.storeFiles(request.files());
    var input = new RunData(data, stored, text);
    var run = eventIngestService.createRun(agent, request.name(), input, new Origin.ManualOrigin());
    return mkRunResponse(run, false);
  }

  /* Run views */

  /// The project's runs matching the filters, one list row each.
  private RunListResponse findRuns(ObjectId projectId, @Nullable ObjectId agentId, Run.@Nullable Status status,
      @Nullable String name, @Nullable ObjectId parentRunId) {
    var items = hitlSearchService.searchRuns(projectId, agentId, status, name, parentRunId).stream()
        .map(this::mkRunSummary)
        .toList();
    return new RunListResponse(items);
  }

  /// Run → its list row; a longer output text is cut to [#OUTPUT_TEXT_LIMIT] characters and ends in `…`.
  private RunSummary mkRunSummary(Run run) {
    var output = run.output();
    var outputText = Utils.abbreviate(output.text(), OUTPUT_TEXT_LIMIT);
    return assistantDtoMapper.toRunSummary(run, outputText, output.data(), output.files().size());
  }

  /// Load a run and build its detail: the run projection, its open requests, its parent and its child count.
  private RunDetailResponse loadRunDetail(ObjectId id, boolean includeWorking) {
    var run = runRepository.findByIdThrow(id);
    var openRequests = hitlQueryService.findOpenRequests(run).stream()
        .map(assistantDtoMapper::toOpenRequest)
        .toList();
    var response = mkRunResponse(run, includeWorking);
    // a deleted parent leaves no ref
    var parent = run.origin().findParent()
        .flatMap(p -> runRepository.findById(p.runId()))
        .map(assistantDtoMapper::toRunRef)
        .orElse(null);
    var childCount = hitlSearchService.countChildRuns(id);
    return new RunDetailResponse(response, openRequests, parent, childCount);
  }

  /// Run → its projection, each file with a signed link; the working area only when asked.
  private RunResponse mkRunResponse(Run run, boolean includeWorking) {
    // one batch resolve covers every file the response shows
    var workingFiles = includeWorking ? run.working().files() : List.<Attachment> of();
    var uploadIds = Stream.of(run.output().files(), run.input().files(), workingFiles)
        .flatMap(List::stream)
        .map(Types.Attachment::uploadId)
        .toList();
    var resolved = uploadService.resolveAll(uploadIds);

    var outputFiles = mkRunFiles(run.output().files(), resolved);
    var output = new RunDataDto(run.output().text(), run.output().data(), outputFiles);
    var inputFiles = mkRunFiles(run.input().files(), resolved);
    var input = new RunDataDto(run.input().text(), run.input().data(), inputFiles);
    var workingFiles1 = mkRunFiles(workingFiles, resolved);
    var working = includeWorking ? new WorkingDataDto(run.working().data(), workingFiles1) : null;
    return new RunResponse(run.id(), run.projectId(), run.agentId(), run.name(), run.currentStepId(), run.status(),
        run.waitingSince(), output, input, working);
  }

  /// Attachments → wire files, each joined with its resolved upload.
  private List<RunFile> mkRunFiles(List<Attachment> files, Map<ObjectId, ResolvedUpload> resolved) {
    return files.stream()
        .map(file -> {
          // a file on a run always has its upload
          var upload = Objects.requireNonNull(resolved.get(file.uploadId()));
          return assistantDtoMapper.toRunFile(file, upload);
        })
        .toList();
  }
}
