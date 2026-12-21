package pumpup.domain.project;

import module java.base;
import lombok.With;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.ProjectTypes.Summary;

import static pumpup.common.Utils.toNonNull;

/// One job: the group its agents belong to, with the context and the connections they share.
/// Indexes: see the _0005, _0010 and _0031 migrations.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param name Display name, case-insensitively unique within a tenant.
/// @param icon A Lucide icon name in kebab-case (`mail`); the name is not checked against Lucide.
/// @param instructions Project-wide markdown the hosted agent reads before the instructions of an agent; `""` when
///        unset.
/// @param metadata Operator-set bag of arbitrary BSON the hosted agent reads for every agent; empty when unset.
/// @param files Named file blobs (claimed uploads) the hosted agent reads as context for every agent.
/// @param mcpConnections Bound [pumpup.domain.integration.McpConnection] ids whose MCP tools the agents get.
/// @param version Bumped on every change — the agent's context-staleness signal.
/// @param owners The [pumpup.domain.auth.User]s who manage the project, always within `members`; empty only after the
///        last
///        owner's account is deleted, until an org admin takes the project over.
/// @param members The users who see the project, its agents and its runs.
/// @param scratchPad Shared state the project's agents write with atomic patches, at most [#SCRATCH_PAD_MAX_BYTES];
///        separate from `metadata`, and a write does not move `version`.
/// @param summary What the project does, for the Playbook. A write does not move `version`.
@With
@Document
public record Project(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotBlank String name,
    @NotNull @Size(max = 64) @Pattern(regexp = Project.ICON_PATTERN) String icon,
    @NotNull String instructions,
    @NotNull org.bson.Document metadata,
    @NotNull List<Attachment> files,
    @NotNull Set<ObjectId> mcpConnections,
    int version,
    @NotNull Set<ObjectId> owners,
    @NotNull Set<ObjectId> members,
    @NotNull org.bson.Document scratchPad,
    @NotNull Summary summary) implements PUDocument {

  /// The shape of a Lucide icon name.
  public static final String ICON_PATTERN = "[a-z0-9-]+";
  /// The icon of a project the chat has not given one yet.
  public static final String DEFAULT_ICON = "layout-grid";
  /// The BSON size cap of the scratch pad, which every turn's message carries.
  public static final int SCRATCH_PAD_MAX_BYTES = 4096;

  @Override
  public boolean equals(Object o) {
    return idEquals(o);
  }

  @Override
  public int hashCode() {
    return idHashCode();
  }

  @Override
  public String toString() {
    return idToString();
  }

  /// Fresh project with no shared context, connections or scratch pad, at version 1, with `ownerId` as its only owner
  /// and
  /// member.
  /// `id`/audit null → Spring fills on insert.
  public static Project create(String name, String icon, ObjectId ownerId) {
    // id null until first save (entity pattern)
    return new Project(toNonNull(null), PUDocMeta.empty(), name, icon, "", new org.bson.Document(),
        List.of(), Set.of(), 1, Set.of(ownerId), Set.of(ownerId), new org.bson.Document(),
        ProjectTypes.Summary.NONE);
  }

  /// Next revision — every write to the shared context or the connections moves it, since they feed the
  /// agent's cached context.
  public Project bumpVersion() {
    return withVersion(version + 1);
  }
}
