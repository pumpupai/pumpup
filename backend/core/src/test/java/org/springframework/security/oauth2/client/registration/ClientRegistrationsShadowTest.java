package org.springframework.security.oauth2.client.registration;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.SpringSecurityCoreVersion;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Our `ClientRegistrations` is a copy of Spring Security 7.2.1's with one edit marked PUMPUP.
class ClientRegistrationsShadowTest {

  /// An upgrade fails here until the copy is taken again from the new tag and the PUMPUP edit reapplied.
  @Test
  void springSecurityIsTheShadowedVersion() {
    assertEquals("7.2.1", SpringSecurityCoreVersion.getVersion());
  }
}
