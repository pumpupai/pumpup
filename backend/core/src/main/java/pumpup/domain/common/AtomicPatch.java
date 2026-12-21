package pumpup.domain.common;

import module java.base;
import lombok.With;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;

import pumpup.common.exceptions.Exceptions.ValidationException;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/// Top-level keys changed by one atomic Mongo update; each key is named in at most one operation.
///
/// @param set Overwrites each key.
/// @param setOnce Writes each key only while every one of them is absent ([#mkFreeCriteria]).
/// @param unset Removes each key.
/// @param inc Adds each number to its key; a missing key starts at 0.
/// @param append Pushes each list of values (a non-list value is one item) onto its key's array.
/// @param addToSet Adds each value of the list not yet in its key's array.
@With
public record AtomicPatch(Document set, Document setOnce, List<String> unset, Document inc, Document append,
    Document addToSet) {

  public AtomicPatch {
    var keys = Stream.of(set.keySet(), setOnce.keySet(), unset, inc.keySet(), append.keySet(), addToSet.keySet())
        .flatMap(Collection::stream)
        .toList();
    var badKeys = keys.stream().filter(key -> key.isBlank() || key.contains(".") || key.startsWith("$")).toList();
    if (!badKeys.isEmpty())
      throw new ValidationException(
          "keys must be non-blank, without '.' and not start with '$': %s".formatted(badKeys));
    var repeated = keys.stream().filter(key -> Collections.frequency(keys, key) > 1).distinct().toList();
    if (!repeated.isEmpty())
      throw new ValidationException("a key may be in one operation only: %s".formatted(repeated));
    var notNumbers = inc.entrySet().stream().filter(e -> !(e.getValue() instanceof Number)).map(Map.Entry::getKey)
        .toList();
    if (!notNumbers.isEmpty())
      throw new ValidationException("inc values must be numbers: %s".formatted(notNumbers));
  }

  public static AtomicPatch empty() {
    return new AtomicPatch(new Document(), new Document(), List.of(), new Document(), new Document(), new Document());
  }

  public boolean isEmpty() {
    return set.isEmpty() && setOnce.isEmpty() && unset.isEmpty() && inc.isEmpty() && append.isEmpty()
        && addToSet.isEmpty();
  }

  /// The patch only unsets keys, so it cannot grow the document.
  public boolean isUnsetOnly() {
    return !unset.isEmpty() && set.isEmpty() && setOnce.isEmpty() && inc.isEmpty() && append.isEmpty()
        && addToSet.isEmpty();
  }

  /// The update of the keys under the document at `root`, a dot path.
  public Update mkUpdate(String root) {
    var update = new Update();
    // setOnce is a plain $set: the filter of mkFreeCriteria makes it write-if-absent
    set.forEach((key, value) -> update.set(mkPath(root, key), value));
    setOnce.forEach((key, value) -> update.set(mkPath(root, key), value));
    unset.forEach(key -> update.unset(mkPath(root, key)));
    inc.forEach((key, value) -> update.inc(mkPath(root, key), (Number) value));
    append.forEach((key, value) -> update.push(mkPath(root, key)).each(mkItems(value)));
    addToSet.forEach((key, value) -> update.addToSet(mkPath(root, key)).each(mkItems(value)));
    return update;
  }

  /// One criterion per setOnce key that it is absent under `root`; empty without setOnce keys.
  public List<Criteria> mkFreeCriteria(String root) {
    return setOnce.keySet().stream().map(key -> where(mkPath(root, key)).exists(false)).toList();
  }

  /// An upper bound on how many bytes the update can add to the document.
  public int calcGrowthBytes() {
    // every written key and value as one document: a bound, since an overwrite or an $addToSet may add less
    var written = new Document(set);
    written.putAll(setOnce);
    written.putAll(inc);
    written.putAll(append);
    written.putAll(addToSet);
    return calcBsonSize(written);
  }

  /// The setOnce keys `current` already holds.
  public Set<String> findHeld(Document current) {
    return setOnce.keySet().stream().filter(current::containsKey).collect(Collectors.toSet());
  }

  /// The encoded BSON size of `document`, as Mongo's `$bsonSize` counts it.
  public static int calcBsonSize(Document document) {
    var raw = new RawBsonDocument(document, new DocumentCodec());
    return raw.getByteBuffer().remaining();
  }

  private static String mkPath(String root, String key) {
    return "%s.%s".formatted(root, key);
  }

  /// The items of an append value: a list's elements, else the value alone.
  private static Object[] mkItems(Object value) {
    return switch (value) {
      case List<?> list -> list.toArray();
      default -> new Object[] { value };
    };
  }
}
