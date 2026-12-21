package pumpup.io.api.common;

import module java.base;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import pumpup.common.exceptions.Exceptions.ApiError;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.PaymentRequiredException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.UnauthorizedException;
import pumpup.common.exceptions.Exceptions.ValidationException;

import static pumpup.common.exceptions.Exceptions.mkViolationMessage;

/// Maps the broad app exceptions to structured [ApiError] bodies (a rejection, not a 500); anything
/// unmapped falls through to a default 500. Scoped to `pumpup.io.api` — kept wired for the next API
/// surface, nothing serves it today — and the live `pumpup.io.rest` multipart controllers; both raise
/// these app exceptions, the RPC surface doesn't.
// HIGHEST_PRECEDENCE so this scoped advice wins over GlobalExceptionHandler's catch-all for those endpoints.
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = { "pumpup.io.api", "pumpup.io.rest" })
public class ApiExceptionHandler {

  @ExceptionHandler(ValidationException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError onValidation(HttpServletRequest request, ValidationException ex) {
    return mkValidationFailed(request, ex.getMessage());
  }

  /// The `validation_failed` body, logged: a caller sees the message, but a webhook sender's rejections are otherwise
  /// invisible to us.
  private static ApiError mkValidationFailed(HttpServletRequest request, String message) {
    log.warn("400 on {}: {}", request.getRequestURI(), message);
    return new ApiError("validation_failed", message);
  }

  @ExceptionHandler(ConflictException.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  public ApiError onConflict(ConflictException ex) {
    return new ApiError("conflict", ex.getMessage());
  }

  /// A racing duplicate insert (unique-index violation) → 409; the agent retries and it resolves.
  @ExceptionHandler(DuplicateKeyException.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  public ApiError onDuplicateKey(DuplicateKeyException ex) {
    return new ApiError("conflict", "Concurrent write conflict; retry");
  }

  @ExceptionHandler(UnauthorizedException.class)
  @ResponseStatus(HttpStatus.UNAUTHORIZED)
  public ApiError onUnauthorized(UnauthorizedException ex) {
    return new ApiError("unauthorized", ex.getMessage());
  }

  @ExceptionHandler(PaymentRequiredException.class)
  @ResponseStatus(HttpStatus.PAYMENT_REQUIRED)
  public ApiError onPaymentRequired(PaymentRequiredException ex) {
    return new ApiError("payment_required", ex.getMessage());
  }

  /// A failed project membership check thrown from inside a handler → 403, as on the RPC surface.
  @ExceptionHandler(AccessDeniedException.class)
  @ResponseStatus(HttpStatus.FORBIDDEN)
  public ApiError onAccessDenied(AccessDeniedException ex) {
    return new ApiError("forbidden", Objects.requireNonNullElse(ex.getMessage(), "Access denied"));
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  @ResponseStatus(HttpStatus.NOT_FOUND)
  public ApiError onNotFound(ResourceNotFoundException ex) {
    return new ApiError("not_found", ex.getMessage());
  }

  /// Bean-validation failure on a `@Valid` request body → the same `validation_failed` 400 as [ValidationException].
  @ExceptionHandler(MethodArgumentNotValidException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError onBodyValidation(HttpServletRequest request, MethodArgumentNotValidException ex) {
    var error = ex.getBindingResult().getFieldErrors().getFirst();
    var message = "%s %s".formatted(error.getField(), error.getDefaultMessage());
    return mkValidationFailed(request, message);
  }

  /// Bean-validation failure raised outside request binding — a domain invariant caught on the Mongo
  /// write by `ValidatingEntityCallback` (e.g. a broken step graph) → the same structured 400, not a 500.
  @ExceptionHandler(ConstraintViolationException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError onConstraintViolation(HttpServletRequest request, ConstraintViolationException ex) {
    var message = mkViolationMessage(ex);
    return mkValidationFailed(request, message);
  }

  /// Constraint violation on a `@RequestParam`/`@PathVariable` (e.g. an out-of-range `limit`) → the same
  /// structured 400, not Spring's default ProblemDetail.
  @ExceptionHandler(HandlerMethodValidationException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError onParamValidation(HttpServletRequest request, HandlerMethodValidationException ex) {
    var message = ex.getAllErrors().stream().findFirst()
        .map(MessageSourceResolvable::getDefaultMessage).orElse("Invalid request parameter");
    return mkValidationFailed(request, message);
  }

  /// Unreadable body — bad enum token, a failed domain invariant (compact ctor), or an unparseable id
  /// surfaced during deserialization → the same structured 400, not a generic message.
  @ExceptionHandler(HttpMessageNotReadableException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public ApiError onUnreadableBody(HttpServletRequest request, HttpMessageNotReadableException ex) {
    var message = Objects.requireNonNullElse(ex.getMostSpecificCause().getMessage(), "Malformed request body");
    return mkValidationFailed(request, message);
  }
}
