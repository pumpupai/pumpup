package pumpup.io.api.common;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.ClientAbortException;
import org.apache.coyote.CloseNowException;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.util.DisconnectedClientHelper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;

import pumpup.common.exceptions.Exceptions;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.external.AnalyticsService;

/// General exception -> HTTP Status responses. Extends the Spring base so framework
/// errors (bad body -> 400, wrong method -> 405) resolve to correct statuses, not /error.
@Slf4j
@RequiredArgsConstructor
@RestControllerAdvice
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  private final AnalyticsService analytics;

  @ExceptionHandler(ResourceNotFoundException.class)
  @ResponseStatus(HttpStatus.NOT_FOUND)
  ErrorResponse resourceNotFoundHandler(ResourceNotFoundException ex) {
    return new ErrorResponse(ex.getMessage());
  }

  /// Bean-validation failure with no request-binding context — most often a domain invariant caught on
  /// the Mongo write by `ValidatingEntityCallback`. A rejection, so 400 rather than the catch-all 500.
  @ExceptionHandler(ConstraintViolationException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  ErrorResponse constraintViolationHandler(ConstraintViolationException ex) {
    return new ErrorResponse(Exceptions.mkViolationMessage(ex));
  }

  /// The client hung up mid-response — HTTP/2 RST_STREAM on a cancelled fetch (`CloseNowException`) or a dropped
  /// HTTP/1.1 connection (`ClientAbortException`). Expected teardown, not a fault, and Spring's own
  /// `DisconnectedClientHelper` only quietens the framework's logging — the catch-all below checks it for the
  /// wrapped case.
  @ExceptionHandler({ ClientAbortException.class, CloseNowException.class })
  void clientDisconnectHandler(IOException ex, HttpServletRequest request, HttpServletResponse response) {
    // the unused response param marks the request handled to Spring — nothing is written to the dead connection
    log.debug("Client disconnected during {} {}: {}", request.getMethod(), request.getRequestURI(), ex.getMessage());
  }

  /// A part over `spring.servlet.multipart.max-file-size`: the base class's 413, plus the `limits:` event.
  @Override
  protected @Nullable ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex,
      HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    // the exception carries no size (Spring rethrows Tomcat's rejection with -1); the cap is config
    analytics.capture("limits:upload_too_large");
    return super.handleMaxUploadSizeExceededException(ex, headers, status, request);
  }

  /// Catch-all backstop: log + track in analytics, return a generic 500 (don't leak internals).
  @ExceptionHandler(Exception.class)
  @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
  @Nullable
  ErrorResponse handleUnexpected(Exception ex, HttpServletRequest request) {
    // a disconnect that breaks the response write arrives wrapped (ServletException -> ... -> the Tomcat type), so
    // the handler above never matches it; a null body marks the request handled with nothing written
    if (DisconnectedClientHelper.isClientDisconnectedException(ex)) {
      log.debug("Client disconnected during {} {}: {}", request.getMethod(), request.getRequestURI(), ex.getMessage());
      return null;
    }
    log.error("Unhandled exception", ex);
    analytics.captureException(ex, "rest", Map.of("path", request.getRequestURI(), "method", request.getMethod()));
    return new ErrorResponse("Internal server error");
  }

  /// Wire shape for every REST error body.
  public record ErrorResponse(String error) {
  }

}
