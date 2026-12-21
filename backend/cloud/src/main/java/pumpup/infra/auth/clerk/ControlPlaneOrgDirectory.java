package pumpup.infra.auth.clerk;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.infra.auth.OrgDirectory;

/// Cloud [OrgDirectory] backed by `ControlPlaneApi.listAdmins()`, removing Clerk Admin (`sk_*`) from tenant pods.
@Service
@RequiredArgsConstructor
public class ControlPlaneOrgDirectory implements OrgDirectory {

  private final ControlPlaneApi controlPlaneApi;

  @Override
  public List<String> listAdminUserIds(String extOrgId) {
    return controlPlaneApi.listAdmins();
  }
}
