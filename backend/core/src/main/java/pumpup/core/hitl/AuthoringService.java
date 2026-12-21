package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;

import pumpup.core.upload.UploadService;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.infra.auth.AuthUtils;

/// Files given as text, stored as uploads: on their own, or for a new agent in one [AgentService] write.
@Service
@RequiredArgsConstructor
public class AuthoringService {

  private final AgentService agentService;
  private final UploadService uploadService;

  /// One project or agent text file.
  ///
  /// @param name Plain file name — the file's name under the run's `project/` or `agent/` dir.
  /// @param content The file's text.
  public record TextFile(@NotBlank String name, @NotNull String content) {
  }

  /// Create an agent in the project at version 1 with its files attached.
  public Agent createAgent(ObjectId projectId, String name, String instructions, Steps steps, Document metadata,
      List<TextFile> files) {
    var attachments = storeFiles(files);
    return agentService.createAgent(projectId, name, instructions, steps, metadata, attachments);
  }

  /// Store each file as a `text/plain` upload under the calling user; the file name becomes the label.
  /// Also the files of a run the assistant starts.
  public List<Attachment> storeFiles(List<TextFile> files) {
    var principal = AuthUtils.getPrincipal();
    return files.stream().map(file -> {
      var bytes = file.content().getBytes(StandardCharsets.UTF_8);
      var content = new ByteArrayResource(bytes);
      var upload = uploadService.store(principal.getName(), content, "text/plain",
          bytes.length);
      return new Attachment(upload.id(), file.name());
    }).toList();
  }
}
