package pumpup.domain.common;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;

/// Marker for Mongo entities that embed [PUDocMeta] via `@Unwrapped`. Records get `id()`,
/// `doc()`, and a covariant `withDoc(...)` for free from their components plus Lombok `@With`.
/// Override `equals`/`hashCode`/`toString` to delegate to [#idEquals]/[#idHashCode]/[#idToString] — the
/// record-generated, component-based versions are wrong here (lazy proxy refs, audit timestamps in equality).
public interface PUDocument extends HasId<ObjectId> {
  @Override
  ObjectId id();

  PUDocMeta doc();

  /// Rebuilds this entity with a new metadata block.
  PUDocument withDoc(PUDocMeta doc);

  default Types.Audit audit() {
    return doc().audit();
  }

  /// Entity equality: same runtime type and id, ignoring every other component.
  default boolean idEquals(@Nullable Object other) {
    return other instanceof PUDocument o && getClass() == o.getClass() && Objects.equals(id(), o.id());
  }

  /// Hash consistent with [#idEquals] — type and id only.
  default int idHashCode() {
    return Objects.hash(getClass(), id());
  }

  /// Debug string: simple class name and id.
  default String idToString() {
    return "%s[id=%s]".formatted(getClass().getSimpleName(), id());
  }
}
