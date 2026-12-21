package pumpup.oss.auth;

import module java.base;
import jakarta.validation.Validation;

import org.junit.jupiter.api.Test;

import pumpup.common.auth.Role;
import pumpup.oss.config.OssUsersProps;
import pumpup.oss.config.OssUsersProps.UserEntry;

import static org.assertj.core.api.Assertions.assertThat;

/// Unit tests for [OssUsersStore] lookup and [OssUsersProps] Jakarta validation rules.
class OssUsersStoreTest {

  @Test
  void looksUpUsersCaseInsensitivelyAndPrecomputesAdminEmails() {
    var props = new OssUsersProps(List.of(
        new UserEntry("Alice@Acme.Test", "$2a$10$hash1", Role.ADMIN, "Alice"),
        new UserEntry("bob@acme.test", "$2a$10$hash2", Role.MEMBER, null)));
    var store = new OssUsersStore(props);

    var alice = store.findByEmail("alice@acme.test").orElseThrow();
    assertThat(alice.normalizedEmail()).isEqualTo("alice@acme.test");
    assertThat(alice.displayName()).isEqualTo("Alice");
    assertThat(alice.role()).isEqualTo(Role.ADMIN);

    var bob = store.findByEmail("BOB@ACME.TEST").orElseThrow();
    assertThat(bob.displayName()).isEqualTo("bob@acme.test");
    assertThat(bob.role()).isEqualTo(Role.MEMBER);
    assertThat(store.adminEmails()).containsExactly("alice@acme.test");
  }

  @Test
  void validatesAtLeastOneAdminAndUniqueEmails() {
    try (var factory = Validation.buildDefaultValidatorFactory()) {
      var validator = factory.getValidator();

      var noAdmin = new OssUsersProps(List.of(new UserEntry("bob@acme.test", "$2a$10$h", Role.MEMBER, null)));
      assertThat(validator.validate(noAdmin)).anyMatch(v -> v.getMessage().contains("ADMIN"));

      var duplicate = new OssUsersProps(List.of(
          new UserEntry("a@acme.test", "$2a$10$h1", Role.ADMIN, null),
          new UserEntry("A@acme.test", "$2a$10$h2", Role.MEMBER, null)));
      assertThat(validator.validate(duplicate)).anyMatch(v -> v.getMessage().contains("duplicate"));
    }
  }
}
