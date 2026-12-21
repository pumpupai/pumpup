package pumpup.infra.auth.clerk;

import module java.base;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import pumpup.controlplane.contract.ControlPlaneApi;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/// Unit test for [ControlPlaneOrgDirectory]: delegates admin resolution to `ControlPlaneApi.listAdmins()`.
@ExtendWith(MockitoExtension.class)
class ControlPlaneOrgDirectoryTest {

  @Mock
  ControlPlaneApi controlPlaneApi;

  @Test
  void delegatesListAdminUserIdsToControlPlane() {
    when(controlPlaneApi.listAdmins()).thenReturn(List.of("user_admin_1", "user_admin_2"));

    var directory = new ControlPlaneOrgDirectory(controlPlaneApi);
    assertThat(directory.listAdminUserIds("org_acme")).containsExactly("user_admin_1", "user_admin_2");
  }
}
