// The dreaded Utils class
package pumpup.common;

import module java.base;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.core.PropertyPath;
import org.springframework.data.core.PropertyReference;

import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.types.Wrappers.Pair;

/// Grab-bag of static helpers with no other home in the module layout.
@Slf4j
public final class Utils {
  private Utils() {
  }

  /// The Mongo field path of `property`, for `Update` and `Sort`, which take strings.
  public static <T, P> String mkPath(PropertyReference<T, P> property) {
    return PropertyPath.of(property).toDotPath();
  }

  /// Shared across request threads, so it must be thread-safe — `RandomGenerator.getDefault()` is not.
  public static final RandomGenerator random = new SecureRandom();

  /// Run `body`, pairing its result with the wall-clock it took.
  public static <T> Pair<T, Duration> timed(Supplier<T> body) {
    var start = System.nanoTime();
    var result = body.get();
    return Pair.of(result, Duration.ofNanos(System.nanoTime() - start));
  }

  /// Mint a time-ordered v7 UUID from the current epoch millis.
  public static UUID mkV7UUID() {
    return UUID.ofEpochMillis(System.currentTimeMillis());
  }

  /// Deterministic system-minted idempotency key: `kind:idHex` — the one format wherever a key is
  /// derived from an entity id, so kinds never collide. No natural id → [#mkV7UUID] instead.
  public static String idemKey(String kind, ObjectId id) {
    return "%s:%s".formatted(kind, id);
  }

  /// Stream of `null`s with a random length in `[min, min+spread)`, default bounds `1`/`10`.
  public static Stream<Void> randVoidStream(@Nullable Integer min, @Nullable Integer spread) {
    var min1 = Objects.requireNonNullElse(min, 1);
    var spread1 = Objects.requireNonNullElse(spread, 10);

    return Stream
        .generate(() -> (Void) null)
        .limit(random.nextInt(spread1) + min1);
  }

  /// Stream of increasing ints from `1`, with a random length in `[min, min+spread)`, default bounds `1`/`10`.
  public static Stream<Integer> randIntStream(@Nullable Integer min, @Nullable Integer spread) {
    var min1 = Objects.requireNonNullElse(min, 1);
    var spread1 = Objects.requireNonNullElse(spread, 10);
    return Stream
        .iterate(1, i -> i + 1)
        .limit(random.nextInt(spread1) + min1);
  }

  /// Re-encode a base64 string (e.g. a digest) as hex.
  public static String b64StringToHex(String base64String) {
    byte[] decodedBytes = Base64.getDecoder().decode(base64String);
    return HexFormat.of().formatHex(decodedBytes);
  }

  /// Concatenate any number of lists into one, preserving order.
  @SafeVarargs
  public static <T> List<T> concatList(List<T>... blocks) {
    var concatBlocks = new ArrayList<T>();
    for (var blockList : blocks) {
      concatBlocks.addAll(blockList);
    }
    return concatBlocks;
  }

  /// Copy of `list` with the element at `index` replaced via `mapper`.
  public static <T> List<T> updateAt(List<T> list, int index, UnaryOperator<T> mapper) {
    return IntStream.range(0, list.size())
        .mapToObj(i -> i == index ? mapper.apply(list.get(i)) : list.get(i))
        .toList();
  }

  /// Replace the element at `index` in `list`, in place, via `mapper`.
  public static <T> void updateAtX(List<T> list, int index, UnaryOperator<T> mapper) {
    list.set(index, mapper.apply(list.get(index)));
  }

  /// Replace the first element of `list` matching `matcher`, in place, via `updater`; empty if none matched.
  public static <T> Optional<T> updateByX(List<T> list, Predicate<T> matcher, UnaryOperator<T> updater) {
    for (int i = 0; i < list.size(); i++) {
      T item = list.get(i);
      if (matcher.test(item)) {
        T updated = updater.apply(item);
        list.set(i, updated);
        return Optional.of(updated);
      }
    }
    return Optional.empty();
  }

  /// First non-null of `value` and `fallback`.
  public static <T> @Nullable T coalesce(@Nullable T value, @Nullable T fallback) {
    return value != null ? value : fallback;
  }

  /// `xs`, or the empty list when null.
  public static <T> List<T> orEmpty(@Nullable List<T> xs) {
    return xs != null ? xs : List.of();
  }

  /// `m`, or the empty map when null.
  public static <K, V> Map<K, V> orEmpty(@Nullable Map<K, V> m) {
    return m != null ? m : Map.of();
  }

  /// `d`, or a new empty document when null: a document is mutable, so never a shared one.
  public static Document orEmpty(@Nullable Document d) {
    return d != null ? d : new Document();
  }

  /// Map `value` through `mapper` if non-null, else `null`.
  public static <T, R> @Nullable R mapIfNonNull(@Nullable T value, Function<@NonNull T, @Nullable R> mapper) {
    return value != null ? mapper.apply(value) : null;
  }

  /// Map `value` through `mapper` if non-null, else `defValue`.
  public static <T, R> R mapIfNonNullDefault(@Nullable T value, Function<@NonNull T, @NonNull R> mapper, R defValue) {
    return value != null ? mapper.apply(value) : defValue;
  }

  /// `value` typed as non-null without a check — for a non-null entity field that is null only until the first
  /// save (entity pattern). Scopes the NullAway opt-out to one argument, not the whole factory.
  @SuppressWarnings("NullAway")
  public static <T> T toNonNull(@Nullable T value) {
    return value;
  }

  /// Domain part of an email address, after the `@`.
  public static String getDomainForEmail(String email) {
    return email.substring(email.indexOf("@") + 1);
  }

  /// `str` cut to at most `maxChars`, never splitting a surrogate pair (an emoji). Replace with commons-lang3's
  /// `StringUtils.truncate` once 3.21 is released: its surrogate-safe version is on `master` only.
  public static String truncate(String str, int maxChars) {
    var end = Math.min(str.length(), maxChars);
    // back off one when the cut would keep only the first half of a pair: a lone half is not valid UTF-8
    var safeEnd = end > 0 && Character.isHighSurrogate(str.charAt(end - 1)) ? end - 1 : end;
    return str.substring(0, safeEnd);
  }

  /// `str` as is when it fits in `maxChars`, else its first `maxChars` (see [#truncate]) with `…` after them.
  public static String abbreviate(String str, int maxChars) {
    return str.length() > maxChars ? truncate(str, maxChars) + "…" : str;
  }

  /// The last `maxChars` of `str`, never splitting a surrogate pair — [#truncate] from the other end.
  public static String truncateStart(String str, int maxChars) {
    var start = Math.max(0, str.length() - maxChars);
    // step forward one when the cut would keep only the second half of a pair
    var safeStart = start > 0 && Character.isLowSurrogate(str.charAt(start)) ? start + 1 : start;
    return str.substring(safeStart);
  }

  /// An `AutoCloseable` whose `close` never throws — for a lock release in try-with-resources.
  public interface ResourceLock extends AutoCloseable {
    /// Unlocking doesn't throw any checked exception.
    @Override
    void close();
  }

  /// Reentrant lock usable in try-with-resources via [#lockAsResource]. Prefer Lombok `@Locked` for
  /// whole-method locking; use this when the locked region doesn't map cleanly to a method.
  public static class CloseableReentrantLock extends ReentrantLock {
    /// Acquire the lock, returning an [AutoCloseable] that releases it.
    public ResourceLock lockAsResource() {
      lock();
      return this::unlock;
    }
  }

  /// Supplier that throws `ResourceNotFoundException(message)` — pass to `Optional#orElseThrow`.
  public static Supplier<RuntimeException> notFound(String message) {
    return () -> {
      throw new ResourceNotFoundException(message);
    };
  }

  /// Marker for ADT-style sum-type arms; the commented `getType()` default was a discriminator
  /// via `getClass().getSimpleName()`.
  public interface ADT {
    //    default @NotNull String getType() {
    //      return getClass().getSimpleName();
    //    }
  }

  /// Random sample of up to `x` elements from `originalList`, order shuffled.
  public static <T> List<T> pickRandomElements(List<T> originalList, int x) {
    List<T> copy = new ArrayList<>(originalList);
    Collections.shuffle(copy);
    // x can exceed the list size — cap it rather than throw
    int size = Math.min(x, copy.size());
    return copy.subList(0, size);
  }
}
