package pumpup.domain.common;

/// An entity that exposes its id, so [PUMongoRepository] can load it again.
public interface HasId<ID> {
  ID id();
}
