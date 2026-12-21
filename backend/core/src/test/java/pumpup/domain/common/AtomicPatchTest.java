package pumpup.domain.common;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import pumpup.common.exceptions.Exceptions.ValidationException;

import static org.junit.jupiter.api.Assertions.*;

/// Unit test: the keys `AtomicPatch` refuses.
class AtomicPatchTest {

  /// A dotted or `$` key would reach inside a value or name an operator, so both are refused.
  @Test
  void refusesDottedAndOperatorKeys() {
    assertThrows(ValidationException.class, () -> AtomicPatch.empty().withSet(new Document("a.b", 1)));
    assertThrows(ValidationException.class, () -> AtomicPatch.empty().withSet(new Document("$where", 1)));
    assertThrows(ValidationException.class, () -> AtomicPatch.empty().withSet(new Document(" ", 1)));
  }

  /// One key named in two operations is refused: Mongo would refuse the conflicting update.
  @Test
  void refusesAKeyInTwoOperations() {
    var both = new Document("n", 1);
    assertThrows(ValidationException.class,
        () -> AtomicPatch.empty().withSet(both).withUnset(List.of("n")));
  }

  /// `inc` takes numbers only.
  @Test
  void refusesANonNumberInc() {
    var inc = new Document("n", "1");
    assertThrows(ValidationException.class,
        () -> AtomicPatch.empty().withInc(inc));
  }
}
