package pumpup.core.assistant;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import com.google.common.collect.ImmutableSet;
import org.bson.types.ObjectId;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import pumpup.common.Utils;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.common.services.DtoValidator;
import pumpup.core.hitl.AuthoringService;
import pumpup.core.hitl.AuthoringService.TextFile;
import pumpup.core.upload.UploadService;
import pumpup.domain.common.Types;
import pumpup.domain.data.Table;
import pumpup.domain.data.TableRepository;
import pumpup.domain.data.TableService;
import pumpup.domain.data.Upload.Owner.Assistant;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.AtomicPatch;
import pumpup.domain.data.Form;
import pumpup.domain.data.FormRepository;
import pumpup.domain.data.FormService;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.data.UploadRepository;
import pumpup.core.assistant.AssistantTypes.CreateAgentRequest;
import pumpup.core.assistant.AssistantTypes.IdResponse;
import pumpup.core.assistant.AssistantTypes.MetadataPatchDto;
import pumpup.core.assistant.AssistantTypes.UpdateAgentRequest;
import pumpup.core.assistant.AssistantTypes.UpdateProjectRequest;
import pumpup.core.assistant.AssistantTypes.UpdateScheduleRequest;
import pumpup.core.assistant.AssistantTypes.UpdateStepsRequest;

/// The assistant's authoring tools on the chat's project ([#CTX_PROJECT], never a model-supplied id) and its agents;
/// an agent
/// of another project is refused. The chat checks the owner once per turn, not per tool.
@Component
@RequiredArgsConstructor
public class ProjectBuildTools {

  /// The chat's [Project], in the tool context.
  public static final String CTX_PROJECT = "project";

  private final ProjectService projectService;
  private final AgentRepository agentRepository;
  private final FormRepository formRepository;
  private final FormService formService;
  private final TableRepository tableRepository;
  private final TableService tableService;
  private final AgentService agentService;
  private final AuthoringService authoringService;
  private final AssistantMapper assistantDtoMapper;
  private final DtoValidator dtoValidator;
  private final UploadService uploadService;
  private final UploadRepository uploadRepository;

  /* Project */

  /// Partially edit the project's display name and icon in one write.
  @Tool(name = "updateProject", description = AssistantPrompts.UPDATE_PROJECT)
  public IdResponse updateProject(
      @ToolParam(required = false, description = AssistantPrompts.UPDATE_PROJECT_NAME) @Nullable String name,
      @ToolParam(required = false, description = AssistantPrompts.UPDATE_PROJECT_ICON) @Nullable String icon,
      ToolContext ctx) {
    var projectId = getChatProject(ctx).id();
    var request = new UpdateProjectRequest(name, icon);
    dtoValidator.validate(request);
    projectService.updateProject(projectId, request.name(), request.icon(), null, List.of(), List.of());
    return new IdResponse(projectId);
  }

  /// Apply an atomic metadata patch to the project's operator-set bag.
  @Tool(name = "updateProjectMetadata", description = AssistantPrompts.UPDATE_PROJECT_METADATA)
  public IdResponse updateProjectMetadata(
      @ToolParam(description = AssistantPrompts.METADATA_PATCH) MetadataPatchDto metadataPatch,
      ToolContext ctx) {
    var projectId = getChatProject(ctx).id();
    var patch = assistantDtoMapper.toMetadataPatch(metadataPatch);
    projectService.updateMetadata(projectId, patch);
    return new IdResponse(projectId);
  }

  /// Replace the connections bound to the project; an unknown id is refused.
  @Tool(name = "updateProjectConnections", description = AssistantPrompts.UPDATE_PROJECT_CONNECTIONS)
  public IdResponse updateProjectConnections(
      @ToolParam(description = AssistantPrompts.UPDATE_PROJECT_CONNECTIONS_CONNECTIONS) List<String> connections,
      ToolContext ctx) {
    var projectId = getChatProject(ctx).id();
    var connectionIds = connections.stream().map(ObjectId::new).collect(ImmutableSet.toImmutableSet());
    projectService.updateMcpConnections(projectId, _ -> connectionIds);
    return new IdResponse(projectId);
  }

  /// Remove keys from the project's scratch pad.
  @Tool(name = "unsetScratchPadKeys", description = AssistantPrompts.UNSET_SCRATCH_PAD_KEYS)
  public IdResponse unsetScratchPadKeys(
      @ToolParam(description = AssistantPrompts.UNSET_SCRATCH_PAD_KEYS_KEYS) List<String> keys,
      ToolContext ctx) {
    var projectId = getChatProject(ctx).id();
    var patch = AtomicPatch.empty().withUnset(keys);
    projectService.patchScratchPad(projectId, patch);
    return new IdResponse(projectId);
  }

  /* Forms */

  /// Create a form, or with `formId` replace that form whole; the form and its agent must be in the project.
  @Tool(name = "saveForm", description = AssistantPrompts.SAVE_FORM)
  public IdResponse saveForm(
      @ToolParam(required = false, description = AssistantPrompts.SAVE_FORM_ID) @Nullable String formId,
      @ToolParam(description = AssistantPrompts.SAVE_FORM_NAME) String name,
      @ToolParam(required = false, description = AssistantPrompts.SAVE_FORM_DESCRIPTION) @Nullable String description,
      @ToolParam(description = AssistantPrompts.AGENT_ID) String agentId,
      @ToolParam(description = AssistantPrompts.SAVE_FORM_FIELDS) List<Field> fields,
      @ToolParam(required = false, description = AssistantPrompts.SAVE_FORM_PUBLIC_LINK) @Nullable Boolean publicLink,
      ToolContext ctx) {
    var agent = loadAgent(ctx, agentId);
    var description1 = Objects.requireNonNullElse(description, "");
    var form = switch (formId) {
      case null -> formService.createForm(agent.projectId(), agent.id(), name, description1, fields);
      case String id -> {
        var current = loadForm(ctx, id);
        yield formService.updateForm(current.id(), agent.id(), name, description1, fields);
      }
    };
    // null keeps the link as it is; a new form starts private
    if (publicLink != null && publicLink != form.hasPublicLink())
      formService.setPublic(form.id(), publicLink);
    return new IdResponse(form.id());
  }

  /// Delete one of the project's forms.
  @Tool(name = "deleteForm", description = AssistantPrompts.DELETE_FORM)
  public IdResponse deleteForm(
      @ToolParam(description = AssistantPrompts.FORM_ID) String formId,
      ToolContext ctx) {
    var form = loadForm(ctx, formId);
    formService.deleteForm(form.id());
    return new IdResponse(form.id());
  }

  /* Tables */

  /// Create a table, or with `tableId` change that table's name, description and key field.
  @Tool(name = "saveTable", description = AssistantPrompts.SAVE_TABLE)
  public IdResponse saveTable(
      @ToolParam(required = false, description = AssistantPrompts.SAVE_TABLE_ID) @Nullable String tableId,
      @ToolParam(description = AssistantPrompts.SAVE_TABLE_NAME) String name,
      @ToolParam(required = false, description = AssistantPrompts.SAVE_TABLE_DESCRIPTION) @Nullable String description,
      @ToolParam(description = AssistantPrompts.SAVE_TABLE_KEY_FIELD) String keyField,
      ToolContext ctx) {
    var project = getChatProject(ctx);
    var description1 = Objects.requireNonNullElse(description, "");
    var table = switch (tableId) {
      case null -> tableService.createTable(project.id(), name, description1, keyField);
      case String id -> {
        var current = loadTable(ctx, id);
        yield tableService.updateTable(current.id(), name, description1, keyField);
      }
    };
    return new IdResponse(table.id());
  }

  /// Delete one of the project's tables with all its rows.
  @Tool(name = "deleteTable", description = AssistantPrompts.DELETE_TABLE)
  public IdResponse deleteTable(
      @ToolParam(description = AssistantPrompts.TABLE_ID) String tableId,
      ToolContext ctx) {
    var table = loadTable(ctx, tableId);
    tableService.deleteTable(table.id());
    return new IdResponse(table.id());
  }

  /// Delete every row of one of the project's tables; the table stays.
  @Tool(name = "clearTableRows", description = AssistantPrompts.CLEAR_TABLE_ROWS)
  public IdResponse clearTableRows(
      @ToolParam(description = AssistantPrompts.TABLE_ID) String tableId,
      ToolContext ctx) {
    var table = loadTable(ctx, tableId);
    tableService.clearRows(table.id());
    return new IdResponse(table.id());
  }

  /* Chat attachments */

  /// Copy an attachment of this chat into the project, or into one of its agents, as `name`; a file of that name there
  /// is replaced. An upload this chat does not hold (another chat's, or released by compaction) is refused.
  @Tool(name = "saveChatFile", description = AssistantPrompts.SAVE_CHAT_FILE)
  public IdResponse saveChatFile(
      @ToolParam(description = AssistantPrompts.SAVE_CHAT_FILE_ID) String uploadId,
      @ToolParam(description = AssistantPrompts.SAVE_CHAT_FILE_NAME) String name,
      @ToolParam(required = false, description = AssistantPrompts.SAVE_CHAT_FILE_AGENT) @Nullable String agentId,
      ToolContext ctx) {
    var project = getChatProject(ctx);
    var upload = uploadRepository.findByIdThrow(new ObjectId(uploadId));
    // a released attachment has no owner
    if (!(upload.owner() instanceof Assistant(var ownerId) && ownerId.equals(project.id())))
      throw new ValidationException("Not an attachment of this chat");
    // the copy comes back unclaimed; attachFiles claims it
    var file = new Attachment(upload.id(), name);
    var copies = uploadService.copyAttachments(List.of(file));
    var targetId = switch (agentId) {
      case null -> projectService.attachFiles(project.id(), copies).id();
      case String id -> agentService.attachFiles(loadAgent(ctx, id).id(), copies).id();
    };
    return new IdResponse(targetId);
  }

  /* Agents */

  /// Create an agent in the project from a whole design; the name is case-insensitively unique in the project.
  @Tool(name = "createAgent", description = AssistantPrompts.CREATE_AGENT)
  public IdResponse createAgent(
      @ToolParam(description = AssistantPrompts.CREATE_AGENT_NAME) String name,
      @ToolParam(description = AssistantPrompts.CREATE_AGENT_INSTRUCTIONS) String instructions,
      @ToolParam(description = AssistantPrompts.CREATE_AGENT_STEPS) Steps steps,
      @ToolParam(required = false, description = AssistantPrompts.CREATE_AGENT_METADATA) @Nullable Map<String, Object> metadata,
      @ToolParam(required = false, description = AssistantPrompts.AGENT_FILES) @Nullable List<TextFile> files,
      ToolContext ctx) {
    var projectId = getChatProject(ctx).id();
    var files1 = Utils.orEmpty(files);
    var request = new CreateAgentRequest(name, instructions, steps, metadata, files1);
    dtoValidator.validate(request);
    var metadata1 = assistantDtoMapper.toDocument(request.metadata());
    var agent = authoringService.createAgent(projectId, request.name(), request.instructions(), request.steps(),
        metadata1, request.files());
    return new IdResponse(agent.id());
  }

  /// Rename the agent in one write that moves the revision.
  @Tool(name = "updateAgent", description = AssistantPrompts.UPDATE_AGENT)
  public IdResponse updateAgent(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String id,
      @ToolParam(description = AssistantPrompts.UPDATE_AGENT_NAME) String name,
      ToolContext ctx) {
    var agent = loadAgent(ctx, id);
    var request = new UpdateAgentRequest(name);
    dtoValidator.validate(request);
    agentService.updateAgent(agent.id(), request.name(), null, List.of(), List.of());
    return new IdResponse(agent.id());
  }

  /// Replace the whole step graph; an edit that would strand live runs without a remap target is refused.
  @Tool(name = "updateAgentSteps", description = AssistantPrompts.UPDATE_AGENT_STEPS)
  public IdResponse updateAgentSteps(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String id,
      @ToolParam(description = AssistantPrompts.UPDATE_AGENT_STEPS_GRAPH) Steps steps,
      @ToolParam(required = false, description = AssistantPrompts.UPDATE_AGENT_STEPS_REMAP) @Nullable Map<String, String> remap,
      ToolContext ctx) {
    var agent = loadAgent(ctx, id);
    var request = new UpdateStepsRequest(steps, remap);
    dtoValidator.validate(request);
    var resolvedRemap = Utils.orEmpty(request.remap());
    agentService.updateSteps(agent.id(), request.steps(), resolvedRemap);
    return new IdResponse(agent.id());
  }

  /// Apply an atomic metadata patch to the agent's operator-set bag.
  @Tool(name = "updateAgentMetadata", description = AssistantPrompts.UPDATE_AGENT_METADATA)
  public IdResponse updateAgentMetadata(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String id,
      @ToolParam(description = AssistantPrompts.METADATA_PATCH) MetadataPatchDto metadataPatch,
      ToolContext ctx) {
    var agent = loadAgent(ctx, id);
    var patch = assistantDtoMapper.toMetadataPatch(metadataPatch);
    agentService.updateMetadata(agent.id(), patch);
    return new IdResponse(agent.id());
  }

  /// Set or remove the agent's run schedule; the next slot is derived server-side.
  @Tool(name = "updateAgentSchedule", description = AssistantPrompts.UPDATE_AGENT_SCHEDULE)
  public IdResponse updateAgentSchedule(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String id,
      @ToolParam(required = false, description = AssistantPrompts.UPDATE_AGENT_SCHEDULE_SCHEDULE) @Nullable Schedule schedule,
      ToolContext ctx) {
    var agent = loadAgent(ctx, id);
    var request = new UpdateScheduleRequest(schedule);
    dtoValidator.validate(request);
    agentService.updateSchedule(agent.id(), request.schedule());
    return new IdResponse(agent.id());
  }

  /// Remove tools from the MCP tools the agent's runs declare from their first call.
  @Tool(name = "removeAgentTools", description = AssistantPrompts.REMOVE_AGENT_TOOLS)
  public IdResponse removeAgentTools(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String id,
      @ToolParam(description = AssistantPrompts.REMOVE_AGENT_TOOLS_NAMES) Set<String> names,
      ToolContext ctx) {
    var agent = loadAgent(ctx, id);
    agentService.removeMcpTools(agent.id(), names);
    return new IdResponse(agent.id());
  }

  /// Hard-delete an agent, cascading its runs and events.
  @Tool(name = "deleteAgent", description = AssistantPrompts.DELETE_AGENT)
  public IdResponse deleteAgent(
      @ToolParam(description = AssistantPrompts.AGENT_ID) String id,
      ToolContext ctx) {
    var agent = loadAgent(ctx, id);
    agentService.deleteAgent(agent.id());
    return new IdResponse(agent.id());
  }

  /* Scope */

  /// The chat's project, from the tool context.
  static Project getChatProject(ToolContext ctx) {
    return (Project) Objects.requireNonNull(ctx.getContext().get(CTX_PROJECT), "project missing from tool context");
  }

  /// The agent `id` names; refused when it is not in the chat's project.
  Agent loadAgent(ToolContext ctx, String id) {
    var project = getChatProject(ctx);
    var agent = agentRepository.findByIdThrow(new ObjectId(id));
    // the framework hands the message back to the model
    if (!agent.projectId().equals(project.id()))
      throw new IllegalArgumentException("This chat can only change project %s".formatted(project.name()));
    return agent;
  }

  /// The table `id` names; refused when it is not in the chat's project.
  Table loadTable(ToolContext ctx, String id) {
    var project = getChatProject(ctx);
    var table = tableRepository.findByIdThrow(new ObjectId(id));
    if (!table.projectId().equals(project.id()))
      throw new IllegalArgumentException("This chat can only use the tables of project %s".formatted(project.name()));
    return table;
  }

  /// The form `id` names; refused when it is not in the chat's project.
  Form loadForm(ToolContext ctx, String id) {
    var project = getChatProject(ctx);
    var form = formRepository.findByIdThrow(new ObjectId(id));
    if (!form.projectId().equals(project.id()))
      throw new IllegalArgumentException("This chat can only change project %s".formatted(project.name()));
    return form;
  }
}
