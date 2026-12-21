package pumpup.domain.auth;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

/// User persistence — `sub` and email lookups plus the create/update/delete helpers [AuthService] drives.
public interface UserRepository extends PUMongoRepository<User, ObjectId> {

  /// Looks up the user by their auth provider's `sub` claim.
  Optional<User> findByExtId(String extId);

  /// Exact, case-sensitive email lookup (Spring Data's default match).
  Optional<User> findByEmail(String email);

  boolean existsByExtId(String extId);

  boolean existsByEmail(String email);

  /// The ids of all users.
  default Set<ObjectId> findAllIds() {
    return findAll().stream().map(User::id).collect(Collectors.toSet());
  }

  /// Deletes every user whose email is in the given list; returns the number removed.
  long deleteByEmailIn(List<String> emails);

  /// Convenience alias of deleteById matching the AuthService call style.
  default void delete(ObjectId id) {
    deleteById(id);
  }
}
