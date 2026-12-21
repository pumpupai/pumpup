package pumpup.common.services;

import module java.base;

import com.mongodb.MongoException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

import pumpup.common.exceptions.Exceptions;

/// Retries a write on MongoDB transient-transaction conflicts from concurrent writes, with jittered backoff —
/// `WriteConflict` included, which Spring mistranslates as non-transient (spring-data-mongodb#5150).
public final class TxnConflictRetry {
  private TxnConflictRetry() {
  }

  private static final RetryTemplate RETRY = mkRetry();

  /// Run `write`, again on each transient conflict, up to 5 attempts; its own exceptions reach the caller unwrapped.
  /// Each attempt must be a whole transaction, so the caller opens it inside `write`.
  public static <T> T invoke(Supplier<T> write) {
    return RETRY.invoke(write);
  }

  /// Build the retry policy and backoff, classified by [#isTransientTxnConflict].
  private static RetryTemplate mkRetry() {
    // 5 attempts in total
    var policy = RetryPolicy.builder()
        .maxRetries(4)
        .delay(Duration.ofMillis(20))
        .jitter(Duration.ofMillis(10))
        .multiplier(2.0)
        .maxDelay(Duration.ofMillis(500))
        .predicate(TxnConflictRetry::isTransientTxnConflict)
        .build();
    return new RetryTemplate(policy);
  }

  /// True if any cause in the chain is a MongoDB exception the driver labelled a transient transaction
  /// error — the precise signal, since Spring may mistranslate a `WriteConflict` (spring-data-mongodb#5150).
  private static boolean isTransientTxnConflict(Throwable t) {
    return Exceptions.streamCauses(t)
        .anyMatch(c -> c instanceof MongoException me
            && me.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL));
  }
}
