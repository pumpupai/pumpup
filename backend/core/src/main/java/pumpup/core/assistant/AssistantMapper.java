package pumpup.core.assistant;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

import pumpup.common.Utils;
import pumpup.core.upload.UploadService.ResolvedUpload;
import pumpup.domain.project.Project;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.Event;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.RunTypes;
import pumpup.domain.project.Agent;
import pumpup.domain.run.Run;
import pumpup.core.assistant.AssistantTypes.ProjectDetailResponse;
import pumpup.core.assistant.AssistantTypes.EventRow;
import pumpup.core.assistant.AssistantTypes.MetadataPatchDto;
import pumpup.core.assistant.AssistantTypes.OpenRequestDto;
import pumpup.core.assistant.AssistantTypes.AgentRef;
import pumpup.core.assistant.AssistantTypes.AgentResponse;
import pumpup.core.assistant.AssistantTypes.RunFile;
import pumpup.core.assistant.AssistantTypes.RunRef;
import pumpup.core.assistant.AssistantTypes.RunSummary;

/// MapStruct boundary for the assistant's tools: entity → read projections and the metadata patch
/// wire → BSON. Request bodies wrap domain [RunTypes] directly, so there's no request-side mapping.
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface AssistantMapper {

  /// Project and its agents → its full projection.
  ProjectDetailResponse toProjectDetailResponse(Project project, List<Agent> agents);

  /// Agent → its id and name.
  AgentRef toAgentRef(Agent agent);

  /// Agent → its discovery projection (its project, name and the step graph).
  AgentResponse toAgentResponse(Agent agent);

  /// A project or agent file → its name; the upload id stays internal.
  default String toFileName(Attachment file) {
    return file.label();
  }

  /// Run and its output as the list shows it → its list row.
  RunSummary toRunSummary(Run run, String outputText, Document outputData, int outputFileCount);

  /// Run → its id, agent and name, as a run detail names its parent.
  RunRef toRunRef(Run run);

  /// A run file and its resolved upload → the wire file with its link.
  @Mapping(target = "name", source = "file.label")
  RunFile toRunFile(Attachment file, ResolvedUpload upload);

  /// A pending request event → one open-request row; `summary` comes off the typed payload.
  default OpenRequestDto toOpenRequest(Event request) {
    var summary = request.requestSummary();
    return new OpenRequestDto(request.id(), request.eventType(), summary, request.timestamp());
  }

  /// Recorded event → its history-row projection (drops tenant/audit meta).
  EventRow toEventRow(Event event);

  /// Free-form JSON body → BSON; null → empty document (payload bodies are non-null).
  default Document toDocument(@Nullable Map<String, Object> body) {
    return body == null ? new Document() : new Document(body);
  }

  /// Request patch DTO → domain [MetadataPatch]; null → empty patch.
  default MetadataPatch toMetadataPatch(@Nullable MetadataPatchDto dto) {
    return switch (dto) {
      case null -> Types.MetadataPatch.empty();
      case MetadataPatchDto(var set, var setOnce, var unset) -> {
        var setDocument = toDocument(set);
        var setOnceDocument = toDocument(setOnce);
        var unsetKeys = Utils.orEmpty(unset);
        yield new MetadataPatch(setDocument, setOnceDocument, unsetKeys);
      }
    };
  }
}
