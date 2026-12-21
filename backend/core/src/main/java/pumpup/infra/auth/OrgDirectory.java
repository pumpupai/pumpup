package pumpup.infra.auth;

import module java.base;

/// Org membership directory for resolving admin users by external org id.
public interface OrgDirectory {

  /// External user ids of the org's admins.
  List<String> listAdminUserIds(String extOrgId);
}
