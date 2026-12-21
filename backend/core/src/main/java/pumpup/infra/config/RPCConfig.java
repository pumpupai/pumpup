package pumpup.infra.config;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;

import jakarta.validation.ConstraintViolationException;

import pumpup.common.exceptions.Exceptions;
import pumpup.external.AnalyticsService;
import com.pumpup.jrpc.api.RpcException;
import com.pumpup.jrpc.api.RpcExceptionTranslator;

/// RPC transport config — currently just the exception translator that maps domain/app exceptions to typed
/// RPC errors.
@Slf4j
@Configuration
public class RPCConfig {

  /// Maps the broad app exceptions to RPC errors at the dispatcher boundary (the RPC twin of the
  /// agent API's `ApiExceptionHandler`) — core/domain stay transport-free.
  @Bean
  public RpcExceptionTranslator rpcExceptionTranslator(AnalyticsService analytics) {
    return t -> switch (t) {
      case Exceptions.ValidationException e -> new RpcException.ValidationException(e.getMessage());
      // a domain invariant caught on the Mongo write (ValidatingEntityCallback), e.g. a broken step graph
      case ConstraintViolationException e ->
        new RpcException.ValidationException(Exceptions.mkViolationMessage(e));
      case Exceptions.ConflictException e -> new RpcException.ConflictException(e.getMessage());
      case DuplicateKeyException _ -> new RpcException.ConflictException("Name already in use");
      case Exceptions.ResourceNotFoundException e -> new RpcException.NotFoundException(e.getMessage());
      case Exceptions.PaymentRequiredException e -> new RpcException.PaymentRequiredException(e.getMessage());
      // method security (@PreAuthorize) denials thrown from inside a procedure
      case AccessDeniedException e ->
        new RpcException.ForbiddenException(Objects.requireNonNullElse(e.getMessage(), "Access denied"));
      // unmapped → the dispatcher's 500 fallback; track it before returning null
      default -> {
        analytics.captureException(t, "rpc");
        yield null;
      }
    };
  }
}
