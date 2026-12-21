package pumpup.infra.auth;

import module java.base;

import org.springframework.security.access.prepost.PreAuthorize;

import pumpup.common.auth.Role;

/// Method-security gate by org [Role] — `@RequiresRole(Role.ADMIN)`. Composes `@PreAuthorize` via
/// annotation templating (`AuthConfig`'s `AnnotationTemplateExpressionDefaults` bean resolves `{value}`).
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@PreAuthorize("hasRole('{value}')")
public @interface RequiresRole {
  /// The org role the caller must hold.
  Role value();
}
