package pumpup.io.rest;

import module java.base;

import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import pumpup.core.upload.UploadService;
import pumpup.core.upload.UploadService.ResolvedUpload;
import pumpup.core.upload.UploadService.UploadRef;
import pumpup.domain.data.Upload;
import pumpup.domain.data.Upload.Owner;
import pumpup.domain.data.Upload.Owner.Assistant;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.auth.ProjectAccess;
import pumpup.infra.auth.ProjectAccess.ProjectOf;
import pumpup.infra.auth.AuthUtils;

/// SPA file uploads (SPA JWT chain) — ops users attach supporting docs/photos to a run. Multipart in,
/// upload id out; the GET refreshes a signed read URL for an already-uploaded file.
@RestController
@RequestMapping("/rest/uploads")
@RequiredArgsConstructor
public class UploadController {

  private final UploadService uploadService;
  private final UploadRepository uploadRepository;
  private final ProjectAccess projectAccess;

  /// Stream the multipart part to the object store under the caller's tenant; returns the upload's id.
  /// The part is disk-spilled (`file-size-threshold: 0B`), so its resource re-reads for the extraction pass.
  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public UploadRef upload(@RequestParam("file") MultipartFile file) {
    var principal = AuthUtils.getPrincipal();
    var upload = uploadService.storePart(principal.getName(), file);
    return new UploadRef(upload.id());
  }

  /// Fresh signed read URL for an attached file (e.g. the page's URL expired), for a member of the file's project.
  @GetMapping("/{id}")
  public ResolvedUpload get(@PathVariable ObjectId id) {
    var upload = uploadRepository.findByIdThrow(id);
    requireMember(upload);
    return uploadService.resolve(upload);
  }

  /// Refuses (403) a caller who is not a member of the project `upload` is attached to, and an assistant attachment
  /// to all but the project's owner; an upload not yet attached, or a template's, is refused to everyone.
  private void requireMember(Upload upload) {
    switch (upload.owner()) {
      case Owner.Run(var runId, _) -> projectAccess.requireMember(ProjectOf.RUN, runId);
      case Owner.Agent(var id) -> projectAccess.requireMember(ProjectOf.AGENT, id);
      case Owner.Project(var id) -> projectAccess.requireMember(id);
      // only the owner uses the assistant
      case Assistant(var id) -> projectAccess.requireOwner(id);
      case null -> throw new AccessDeniedException("This file is not attached to anything yet");
    }
  }
}
