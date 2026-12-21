package pumpup.domain.project;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import pumpup.domain.common.Types.MetadataPatch;

import static org.junit.jupiter.api.Assertions.*;

/// Unit test: `MetadataPatch#applyTo` — `set`/`set_once`/`unset` semantics against a plain `Document`,
/// and that the input is never mutated.
class MetadataPatchTest {

  /// `set` overwrites an existing key and leaves the rest of the document alone.
  @Test
  void setOverwritesExisting() {
    var current = new Document("a", 1).append("b", 2);
    var patch = new MetadataPatch(new Document("a", 99), new Document(), List.of());
    var result = patch.applyTo(current);
    assertEquals(99, result.get("a"));
    assertEquals(2, result.get("b"));
  }

  /// `set_once` writes only when the key is absent; an existing key is left untouched.
  @Test
  void setOnceWritesOnlyWhenAbsent() {
    var current = new Document("a", 1);
    var patch = new MetadataPatch(new Document(), new Document("a", 99).append("c", 3), List.of());
    var result = patch.applyTo(current);
    assertEquals(1, result.get("a"), "existing key not overwritten by setOnce");
    assertEquals(3, result.get("c"), "absent key written by setOnce");
  }

  /// `unset` removes the named keys and leaves the rest of the document alone.
  @Test
  void unsetRemovesKeys() {
    var current = new Document("a", 1).append("b", 2);
    var patch = new MetadataPatch(new Document(), new Document(), List.of("a"));
    var result = patch.applyTo(current);
    assertFalse(result.containsKey("a"));
    assertEquals(2, result.get("b"));
  }

  /// `applyTo` returns a new document — the input document is never mutated.
  @Test
  void doesNotMutateInput() {
    var current = new Document("a", 1);
    var patch = new MetadataPatch(new Document("a", 2), new Document(), List.of());
    patch.applyTo(current);
    assertEquals(1, current.get("a"), "input document left untouched");
  }
}
