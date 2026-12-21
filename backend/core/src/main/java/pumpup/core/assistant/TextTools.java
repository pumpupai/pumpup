package pumpup.core.assistant;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriTemplate;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.hitl.AuthoringService;
import pumpup.core.hitl.AuthoringService.TextFile;
import pumpup.core.skill.SkillService;
import pumpup.core.upload.UploadService;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;
import pumpup.core.assistant.TextTools.TextPath.AgentFile;
import pumpup.core.assistant.TextTools.TextPath.AgentInstructions;
import pumpup.core.assistant.TextTools.TextPath.ProjectFile;
import pumpup.core.assistant.TextTools.TextPath.ProjectInstructions;
import pumpup.core.assistant.TextTools.TextPath.Reference;
import pumpup.core.assistant.TextTools.TextPath.SkillFile;
import pumpup.core.assistant.TextTools.TextPath.StepInstructions;

/// The assistant's text tools over one path space: the instructions of the project, its agents and their steps, the
/// project and agent files, and the references shipped with the backend and the org's skills' files (read-only).
@Component
@RequiredArgsConstructor
public class TextTools {

  private final ProjectBuildTools buildTools;
  private final ProjectRepository projectRepository;
  private final ProjectService projectService;
  private final AgentService agentService;
  private final AuthoringService authoringService;
  private final UploadService uploadService;
  private final SkillService skillService;

  /// Where a text lives, parsed from a tool's `path`.
  sealed interface TextPath {
    record ProjectInstructions() implements TextPath {
    }

    record AgentInstructions(String agentId) implements TextPath {
    }

    record StepInstructions(String agentId, String stepId) implements TextPath {
    }

    record ProjectFile(String name) implements TextPath {
    }

    record AgentFile(String agentId, String name) implements TextPath {
    }

    record Reference(String name) implements TextPath {
    }

    record SkillFile(String key, String path) implements TextPath {
    }
  }

  /// One path shape and the [TextPath] its variables make.
  private record Route(UriTemplate template, Function<Map<String, String>, TextPath> mk) {
  }

  // a variable matches no '/', and a file name has none; the project's instructions come first, since
  // instructions/{agentId}.md matches them too; a matched template binds every variable it names
  @SuppressWarnings("NullAway")
  private static final List<Route> ROUTES = List.of(
      new Route(new UriTemplate("instructions/project.md"), _ -> new ProjectInstructions()),
      new Route(new UriTemplate("instructions/{agentId}.md"), v -> new AgentInstructions(v.get("agentId"))),
      new Route(new UriTemplate("instructions/{agentId}/{stepId}.md"),
          v -> new StepInstructions(v.get("agentId"), v.get("stepId"))),
      new Route(new UriTemplate("project/{name}"), v -> new ProjectFile(v.get("name"))),
      new Route(new UriTemplate("agent/{agentId}/{name}"), v -> new AgentFile(v.get("agentId"), v.get("name"))),
      new Route(new UriTemplate("ref/{name}"), v -> new Reference(v.get("name"))),
      // a skill's file can sit in a subfolder, so its path may hold '/'
      new Route(new UriTemplate("skill/{key}/{path:.+}"), v -> new SkillFile(v.get("key"), v.get("path"))));

  /// The [TextPath] `path` names; an unknown shape is refused.
  static TextPath parsePath(String path) {
    return ROUTES.stream()
        .filter(r -> r.template().matches(path))
        .findFirst()
        .map(r -> r.mk().apply(r.template().match(path)))
        .orElseThrow(() -> new ValidationException("Unknown path: %s".formatted(path)));
  }

  /* Tools */

  /// Read a window of numbered lines of the text at `path`.
  @Tool(name = "readText", description = AssistantPrompts.READ_TEXT)
  public String readText(
      @ToolParam(description = AssistantPrompts.TEXT_PATH) String path,
      @ToolParam(required = false, description = AssistantPrompts.FILE_OFFSET) @Nullable Integer offset,
      @ToolParam(required = false, description = AssistantPrompts.FILE_LIMIT) @Nullable Integer limit,
      ToolContext ctx) {
    var textPath = parsePath(path);
    var text = readFrom(textPath, ctx);
    return TextWindow.read(path, text, offset, limit);
  }

  /// Create or replace the whole text at `path`.
  @Tool(name = "writeText", description = AssistantPrompts.WRITE_TEXT)
  public String writeText(
      @ToolParam(description = AssistantPrompts.TEXT_PATH) String path,
      @ToolParam(description = AssistantPrompts.WRITE_TEXT_CONTENT) String content,
      ToolContext ctx) {
    var textPath = parsePath(path);
    writeTo(textPath, content, ctx);
    return "Updated %s".formatted(path);
  }

  /// Replace exact text at `path` with agent-utils `Edit`'s rules, leaving the rest as stored.
  @Tool(name = "editText", description = AssistantPrompts.EDIT_TEXT)
  public String editText(
      @ToolParam(description = AssistantPrompts.TEXT_PATH) String path,
      @ToolParam(description = AssistantPrompts.EDIT_TEXT_OLD) String old_string,
      @ToolParam(description = AssistantPrompts.EDIT_TEXT_NEW) String new_string,
      @ToolParam(required = false, description = AssistantPrompts.EDIT_TEXT_REPLACE_ALL) @Nullable Boolean replace_all,
      ToolContext ctx) {
    var textPath = parsePath(path);
    var text = readFrom(textPath, ctx);
    var edited = replaceText(text, old_string, new_string, Boolean.TRUE.equals(replace_all));
    writeTo(textPath, edited, ctx);
    return "Updated %s".formatted(path);
  }

  /// `text` with `oldString` replaced by `newString`; refused when `oldString` is empty, when they are equal, when
  /// `oldString` is not found, or when it occurs more than once and `replaceAll` is false.
  static String replaceText(String text, String oldString, String newString, boolean replaceAll) {
    // the messages go back to the model, which retries
    if (oldString.isEmpty())
      throw new ValidationException("old_string must not be empty");
    if (oldString.equals(newString))
      throw new ValidationException("old_string and new_string must be different");
    var count = Pattern.compile(Pattern.quote(oldString)).matcher(text).results().count();
    return switch (count) {
      case 0L -> throw new ValidationException("old_string not found");
      case long n when n > 1 && !replaceAll -> throw new ValidationException(
          "old_string appears %d times; add surrounding text so it is unique, or use replace_all".formatted(n));
      case long _ -> text.replace(oldString, newString);
    };
  }

  /// Delete the file at `path`; instructions and references are refused.
  @Tool(name = "deleteText", description = AssistantPrompts.DELETE_TEXT)
  public String deleteText(
      @ToolParam(description = AssistantPrompts.TEXT_PATH) String path,
      ToolContext ctx) {
    var textPath = parsePath(path);
    switch (textPath) {
      case ProjectInstructions _,AgentInstructions _,StepInstructions _ ->
        throw new ValidationException("Instructions cannot be deleted; change them with writeText or editText");
      case ProjectFile(var name) -> {
        var projectId = ProjectBuildTools.getChatProject(ctx).id();
        projectService.updateProject(projectId, null, null, null, List.of(), List.of(name));
      }
      case AgentFile(var agentId, var name) -> {
        var agent = buildTools.loadAgent(ctx, agentId);
        agentService.updateAgent(agent.id(), null, null, List.of(), List.of(name));
      }
      case Reference _ -> throw new ValidationException("A reference is read-only");
      case SkillFile _ -> throw new ValidationException("A skill's file is read-only");
    }
    return "Deleted %s".formatted(path);
  }

  /// Copy the text at `from` to `to`, server side; a file at `to` is replaced, and a read-only `to` is refused.
  @Tool(name = "copyFile", description = AssistantPrompts.COPY_FILE)
  public String copyFile(
      @ToolParam(description = AssistantPrompts.COPY_FILE_FROM) String from,
      @ToolParam(description = AssistantPrompts.COPY_FILE_TO) String to,
      ToolContext ctx) {
    var source = parsePath(from);
    var text = readFrom(source, ctx);
    var target = parsePath(to);
    writeTo(target, text, ctx);
    return "Copied %s to %s".formatted(from, to);
  }

  /* Read */

  /// The whole text at `path`, as stored now.
  private String readFrom(TextPath path, ToolContext ctx) {
    // each read loads the stored text, not the turn-start snapshot, so this turn's earlier writes count
    return switch (path) {
      case ProjectInstructions() -> loadProject(ctx).instructions();
      case AgentInstructions(var agentId) -> buildTools.loadAgent(ctx, agentId).instructions();
      case StepInstructions(var agentId, var stepId) -> {
        var agent = buildTools.loadAgent(ctx, agentId);
        yield findStep(agent, stepId).instructions();
      }
      case ProjectFile(var name) -> {
        var project = loadProject(ctx);
        yield readFile(project.files(), name);
      }
      case AgentFile(var agentId, var name) -> {
        var agent = buildTools.loadAgent(ctx, agentId);
        yield readFile(agent.files(), name);
      }
      case Reference(var name) -> readReference(name);
      case SkillFile(var key, var file) -> skillService.readFile(key, file);
    };
  }

  /// The text of the file labelled `name` in `files`; an unknown name or a non-text file is refused.
  private String readFile(List<Attachment> files, String name) {
    var file = Types.Attachment.findByLabel(files, name);
    return uploadService.readText(file.uploadId());
  }

  /// The reference `name` from the classpath's `ref/`; an unknown name is refused.
  @SneakyThrows
  private static String readReference(String name) {
    var resource = new ClassPathResource("ref/%s".formatted(name));
    if (!resource.exists())
      throw new ValidationException("Unknown reference: %s".formatted(name));
    return resource.getContentAsString(StandardCharsets.UTF_8);
  }

  /* Write */

  /// Replace the text at `path` with `text`; a file not there yet is created.
  private void writeTo(TextPath path, String text, ToolContext ctx) {
    switch (path) {
      case ProjectInstructions() -> {
        var projectId = ProjectBuildTools.getChatProject(ctx).id();
        projectService.updateProject(projectId, null, null, text, List.of(), List.of());
      }
      case AgentInstructions(var agentId) -> {
        var agent = buildTools.loadAgent(ctx, agentId);
        agentService.updateAgent(agent.id(), null, text, List.of(), List.of());
      }
      case StepInstructions(var agentId, var stepId) -> {
        var agent = buildTools.loadAgent(ctx, agentId);
        writeStepInstructions(agent, stepId, text);
      }
      case ProjectFile(var name) -> {
        var projectId = ProjectBuildTools.getChatProject(ctx).id();
        // a file of the same name is replaced
        var file = new TextFile(name, text);
        var added = authoringService.storeFiles(List.of(file));
        projectService.updateProject(projectId, null, null, null, added, List.of());
      }
      case AgentFile(var agentId, var name) -> {
        var agent = buildTools.loadAgent(ctx, agentId);
        var file = new TextFile(name, text);
        var added = authoringService.storeFiles(List.of(file));
        agentService.updateAgent(agent.id(), null, null, added, List.of());
      }
      case Reference _ -> throw new ValidationException("A reference is read-only");
      case SkillFile _ -> throw new ValidationException("A skill's file is read-only");
    }
  }

  /// Swap one step's instructions; the ids and exits stay, so no live run strands.
  private void writeStepInstructions(Agent agent, String stepId, String text) {
    var steps = agent.steps();
    var step = findStep(agent, stepId);
    var edited = new Step(step.id(), step.label(), step.owner(), step.group(), step.exitIds(), text,
        step.checklist());
    var stepList = steps.steps().stream().map(s -> s.id().equals(stepId) ? edited : s).toList();
    var steps1 = new Steps(steps.initialStepId(), stepList);
    agentService.updateSteps(agent.id(), steps1, Map.of());
  }

  /* Scope */

  /// The chat's project as stored now.
  private Project loadProject(ToolContext ctx) {
    var projectId = ProjectBuildTools.getChatProject(ctx).id();
    return projectRepository.findByIdThrow(projectId);
  }

  /// The agent's step of that id; refused when there is none.
  private static Step findStep(Agent agent, String stepId) {
    return agent.steps().findStepById(stepId)
        .orElseThrow(() -> new ValidationException("Unknown step %s in agent %s".formatted(stepId, agent.name())));
  }
}
