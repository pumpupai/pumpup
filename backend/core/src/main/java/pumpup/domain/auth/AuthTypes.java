package pumpup.domain.auth;

import module java.base;

import org.bson.types.ObjectId;

/// Auth value types scoped to core's Mongo user/tenant model ([AuthUser]).
public final class AuthTypes {
  private AuthTypes() {
  }

  /// A signed-in user's DB identity, cached by external user id in `AuthService`.
  ///
  /// @param extTenantId The external org id of the tenant the user was pinned to at signup.
  public record AuthUser(ObjectId userId, ObjectId tenantId, String extTenantId, ZoneId timezone, Locale locale) {

    /// The cacheable slice of a user and its tenant.
    public static AuthUser of(User user, Tenant tenant) {
      return new AuthUser(user.id(), tenant.id(), tenant.extId(), user.timezone(), user.locale());
    }
  }
}
