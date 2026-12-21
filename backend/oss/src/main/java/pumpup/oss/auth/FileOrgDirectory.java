package pumpup.oss.auth;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.infra.auth.OrgDirectory;

/// Single-org [OrgDirectory] for OSS: returns external user ids matching `ADMIN` entries in `users.yaml`.
@Component
@RequiredArgsConstructor
public class FileOrgDirectory implements OrgDirectory {

  private final UserRepository userRepository;
  private final OssUsersStore usersStore;

  @Override
  public List<String> listAdminUserIds(String extOrgId) {
    var adminEmails = usersStore.adminEmails();
    return userRepository.findAll().stream()
        .filter(u -> adminEmails.stream().anyMatch(e -> e.equalsIgnoreCase(u.email())))
        .map(User::extId)
        .toList();
  }
}
