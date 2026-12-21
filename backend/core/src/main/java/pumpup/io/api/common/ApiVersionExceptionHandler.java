package pumpup.io.api.common;

import lombok.RequiredArgsConstructor;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import pumpup.common.exceptions.Exceptions.ApiError;
import pumpup.infra.config.AppConfig.ApiVersion;

/// Unscoped advice for the version gate: [InvalidApiVersionException] fires at handler-*mapping* time
/// (no handler selected), where the package-scoped [ApiExceptionHandler] doesn't apply. `/api/**` is
/// kept wired for the next API surface — nothing serves it today.
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
@RequiredArgsConstructor
public class ApiVersionExceptionHandler {

  private final ApiVersion apiVersion;

  /// Stale/unknown client version → 426 + the server's current version: the lockstep "upgrade and retry" signal.
  @ExceptionHandler(InvalidApiVersionException.class)
  public ResponseEntity<ApiError> onInvalidVersion(InvalidApiVersionException ex) {
    var error = new ApiError("upgrade_required",
        "Unsupported API version %s; current is %s".formatted(ex.getVersion(), apiVersion.value()));
    return ResponseEntity.status(HttpStatus.UPGRADE_REQUIRED)
        .header(ApiVersion.SERVER_HEADER, apiVersion.value())
        .body(error);
  }
}
