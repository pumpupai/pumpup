package pumpup.common.exceptions;

import module java.base;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;

/// Namespace for the app's exception hierarchy — the same types drive error mapping on every surface.
@SuppressWarnings("serial")
public class Exceptions {
  private Exceptions() {
  }

  /// Base unchecked exception for the app's own error conditions; subclasses map to a status per surface.
  public static class PUException extends RuntimeException {
    public PUException(String message, Throwable cause) {
      super(message, cause);
    }

    public PUException(String message) {
      super(message);
    }

    public PUException() {
      super("Something went wrong");
    }

    /// Message required at construction (null-marked ctor params) — narrows Throwable's nullable contract.
    @Override
    public String getMessage() {
      return Objects.requireNonNull(super.getMessage());
    }
  }

  /// Throw `PUException(message)` from an expression position — the `T` return lets it stand in for any value.
  public static <T> T doPUException(String message) {
    throw new PUException(message);
  }

  /// Throw the default `PUException` from an expression position.
  public static <T> T doPUException() {
    throw new PUException();
  }

  /// Failure at an external integration boundary (third-party call, IO) — distinct from a domain rule violation.
  public static class IntegrationException extends PUException {
    public IntegrationException(String message) {
      super(message);
    }

    public IntegrationException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /// A rejected input failed validation — maps to HTTP 400.
  public static class ValidationException extends PUException {
    public ValidationException(String message) {
      super(message);
    }
  }

  /// A request conflicts with current state (maps to HTTP 409) — e.g. an undeclared state transition.
  public static class ConflictException extends PUException {
    public ConflictException(String message) {
      super(message);
    }
  }

  /// A call failed its credential or signature check — maps to HTTP 401.
  public static class UnauthorizedException extends PUException {
    public UnauthorizedException(String message) {
      super(message);
    }
  }

  /// The tenant's billing state refuses the operation (no credits, lapsed subscription) — maps to HTTP 402.
  public static class PaymentRequiredException extends PUException {
    public PaymentRequiredException(String message) {
      super(message);
    }
  }

  /// Marks a code path intentionally not yet implemented.
  public static class NotImplementedException extends PUException {
    public NotImplementedException(String message) {
      super(message);
    }
  }

  /// A requested entity doesn't exist — maps to HTTP 404 on REST and RPC; in an assistant tool it returns to the model.
  public static class ResourceNotFoundException extends PUException {
    public ResourceNotFoundException(String message) {
      super(message);
    }

    public ResourceNotFoundException() {
      this("Item not found");
    }
  }

  /// Structured error body for the public agent API — a typed `code` agents branch on, plus a message.
  public record ApiError(String code, String message) {
  }

  /// Flatten a bean-validation failure to one message — every error body we emit carries a single string.
  /// Shared by REST, RPC and Mongo-write validation so a violation reads the same on all three surfaces.
  public static String mkViolationMessage(ConstraintViolationException ex) {
    return ex.getConstraintViolations().stream().map(ConstraintViolation::getMessage)
        .collect(Collectors.joining("; "));
  }

  /// `t` and its causes, outermost first.
  public static Stream<Throwable> streamCauses(Throwable t) {
    return Stream.iterate(t, Objects::nonNull, Throwable::getCause);
  }

  /// The first exception of `type` in `t`'s cause chain, `t` included.
  public static <T extends Throwable> Optional<T> findCause(Throwable t, Class<T> type) {
    return streamCauses(t).filter(type::isInstance).map(type::cast).findFirst();
  }

}
