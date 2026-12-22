package pumpup.ce.auth;

import module java.base;

import org.springframework.stereotype.Component;

import pumpup.common.auth.Role;
import pumpup.ce.config.CeUsersProps;
import pumpup.ce.config.CeUsersProps.UserEntry;

/// In-memory lookup over validated [CeUsersProps] loaded at boot from `users.yaml`.
@Component
public class CeUsersStore {

  private final Map<String, UserEntry> byEmail;
  private final List<String> adminEmails;

  public CeUsersStore(CeUsersProps usersProps) {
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
