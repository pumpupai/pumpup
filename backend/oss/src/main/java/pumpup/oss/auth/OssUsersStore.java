package pumpup.oss.auth;

import module java.base;

import org.springframework.stereotype.Component;

import pumpup.common.auth.Role;
import pumpup.oss.config.OssUsersProps;
import pumpup.oss.config.OssUsersProps.UserEntry;

/// In-memory lookup over validated [OssUsersProps] loaded at boot from `users.yaml`.
@Component
public class OssUsersStore {

  private final Map<String, UserEntry> byEmail;
  private final List<String> adminEmails;

  public OssUsersStore(OssUsersProps usersProps) {
    this.byEmail = usersProps.users().stream()
        .collect(Collectors.toUnmodifiableMap(UserEntry::normalizedEmail, Function.identity()));
    this.adminEmails = usersProps.users().stream()
        .filter(u -> u.role() == Role.ADMIN)
        .map(UserEntry::normalizedEmail)
        .toList();
  }

  /// Looks up a user by email (case-insensitive).
  public Optional<UserEntry> findByEmail(String email) {
    return Optional.ofNullable(byEmail.get(email.trim().toLowerCase(Locale.ROOT)));
  }

  /// Returns all lowercased emails configured with `ADMIN` role.
  public List<String> adminEmails() {
    return adminEmails;
  }
}
