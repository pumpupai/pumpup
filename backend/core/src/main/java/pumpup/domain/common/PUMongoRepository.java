package pumpup.domain.common;

import module java.base;

import org.springframework.core.ResolvableType;
import org.springframework.data.repository.ListCrudRepository;
import org.springframework.data.repository.ListPagingAndSortingRepository;
import org.springframework.data.repository.NoRepositoryBean;

import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;

/// PU-specific Mongo repository base — replaces [org.springframework.data.mongodb.repository.MongoRepository],
/// drops QueryByExample so repos can pick QBE or QueryDSL per case, and adds the shared
/// `findByIdThrow` / `updateById` defaults so subclasses don't each redefine them.
@NoRepositoryBean
public interface PUMongoRepository<T extends HasId<ID>, ID>
    extends
    ListCrudRepository<T, ID>,
    ListPagingAndSortingRepository<T, ID> {

  /// Inserts `entity`, assuming it is new — skips the existence check `save` performs; use the returned
  /// instance, as the store may hand back a changed copy. Prefer [#save] unless that check is the cost.
  <S extends T> S insert(S entity);

  /// Batched [#insert] for entities all assumed new.
  <S extends T> List<S> insert(Iterable<S> entities);

  /// `findById` or a 404 naming the entity type and the id ("Unknown run: …").
  default T findByIdThrow(ID id) {
    return findById(id).orElseThrow(() -> new ResourceNotFoundException(mkNotFoundMessage(id)));
  }

  /// "Unknown <entity>: <id>", the entity named from the repository's type argument.
  private String mkNotFoundMessage(ID id) {
    // getClass() is the Spring Data proxy, which implements the concrete repository interface
    var entity = ResolvableType.forClass(getClass()).as(PUMongoRepository.class).getGeneric(0).toClass();
    return "Unknown %s: %s".formatted(entity.getSimpleName(), id);
  }

  /// The stored state of `entity` now: an entity is an immutable record, so a write elsewhere leaves it stale.
  default T refresh(T entity) {
    return findByIdThrow(entity.id());
  }

  /// Load-or-404, apply the modifier (record-style), save — the shape of every single-entity edit.
  default T updateById(ID id, UnaryOperator<T> modifier) {
    var entity = findByIdThrow(id);
    return save(modifier.apply(entity));
  }
}
