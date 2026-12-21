package pumpup.domain.project;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.UploadClaimService;
import pumpup.domain.data.Upload.Owner;

/// The context a project and an agent each hold: the file list edits with their upload claims and releases,
/// and the metadata bag with its `env` rule. Callers run the file edits inside their own transaction.
@Service
@RequiredArgsConstructor
public class ContextService {

  private final UploadClaimService uploadClaimService;

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final TypeReference<Map<String, String>> ENV_TYPE = new TypeReference<>() {
  };
  /// A shell-safe env var name.
  private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  /// The file list after `remove` (by name; an unknown name is refused) then `add` (a same-label file
  /// replaces); each added upload is claimed for `owner`, and the removed and replaced ones are released.
  List<Attachment> doFileChanges(List<Attachment> current, List<Attachment> add, List<String> remove, Owner owner) {
    // refuse the whole edit when a name to remove is not on the list
    var labels = current.stream().map(Types.Attachment::label).collect(Collectors.toSet());
    var unknown = remove.stream().filter(name -> !labels.contains(name)).toList();
    if (!unknown.isEmpty())
      throw new ValidationException("No such file: %s".formatted(String.join(", ", unknown)));

    // split the current files into the ones to remove (true) and the ones to keep (false)
    var split = current.stream().collect(Collectors.partitioningBy(file -> remove.contains(file.label())));
    // partitioningBy always holds both keys
    var removedFiles = split.get(true);
    var keptFiles = split.get(false);

    // removed side: release each upload, so the sweep deletes it
    removedFiles.stream().map(Types.Attachment::uploadId).forEach(uploadClaimService::release);

    // kept side: claim the added uploads, then union them on — removal ran first, so a name in both lists
    // ends up as the new file; an upload a same-label file replaced is released
    add.stream().map(Types.Attachment::uploadId).distinct()
        .forEach(uploadId -> uploadClaimService.claim(uploadId, owner));
    var merged = Types.Attachment.mkUnion(keptFiles, add);
    merged.second().forEach(uploadClaimService::release);
    return merged.first();
  }

  /// The file list without `uploadId`, its claim released; an id that is not on the list is refused.
  List<Attachment> detach(List<Attachment> current, ObjectId uploadId) {
    if (current.stream().noneMatch(f -> f.uploadId().equals(uploadId)))
      throw new ValidationException("No such file: %s".formatted(uploadId));
    uploadClaimService.release(uploadId);
    return current.stream().filter(f -> !f.uploadId().equals(uploadId)).toList();
  }

  /// `current` with the patch applied (set / setOnce / unset over top-level keys); a bad `env` is refused.
  static Document patchMetadata(Document current, MetadataPatch patch) {
    var metadata = patch.applyTo(current);
    mkEnv(metadata); // refuses a bad env entry
    return metadata;
  }

  /// The sandbox env vars of an agent in its project: the project's `env` values, with the agent's over them.
  public static Map<String, String> mkEnv(Project project, Agent agent) {
    var env = new HashMap<>(mkEnv(project.metadata()));
    var agentEnv = mkEnv(agent.metadata());
    env.putAll(agentEnv);
    return env;
  }

  /// The metadata's `env` object as sandbox env vars, name → text; refuses a bad name or a non-scalar value.
  static Map<String, String> mkEnv(Document metadata) {
    Map<String, String> env;
    try {
      // Jackson takes a string, number or boolean as its text and refuses an object or a list
      env = JSON.convertValue(metadata.getOrDefault("env", Map.of()), ENV_TYPE);
    } catch (JacksonException _) {
      throw new ValidationException("metadata env must be an object of NAME: string, number or boolean");
    }
    var badNames = env.keySet().stream().filter(Predicate.not(ENV_NAME.asMatchPredicate())).toList();
    if (!badNames.isEmpty())
      throw new ValidationException("metadata env names must be letters, digits and _: %s".formatted(badNames));
    return env;
  }
}
