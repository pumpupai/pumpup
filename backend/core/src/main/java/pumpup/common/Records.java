package pumpup.common;

import module java.base;
import org.jspecify.annotations.Nullable;

/// Helpers for partial updates of immutable Java records.
///
/// Two strategies live here; pick the one that matches your situation.
///
/// ## 1. [#update(Object)] — fluent, compile-time-safe per-field pairing
///
/// ```
/// var updated = Records.update(existing)
///     .with(input.name(), Project::withName)
///     .with(input.description(), Project::withDescription)
///     .build();
/// ```
///
/// Each `.with(value, wither)` pair is type-checked by the compiler — wrong-type pairings
/// fail at build. Best when fields are few, or when compile-time strictness matters more
/// than convenience. Failure mode to watch: omission — adding a new input field requires
/// remembering to add a `.with(...)` line.
///
/// ## 2. [#applyUpdate(Record, Record)] — reflective, automatic propagation
///
/// ```
/// var updated = Records.applyUpdate(existing, input);
/// ```
///
/// Walks both records' canonical components by name; non-null input values override the
/// matching field on `existing`. Best for large entities or where churn is high — new
/// fields propagate automatically. Failure mode to watch: silent no-op on field-name
/// typos between input and entity (no compile-time check).
///
/// ## Tradeoffs at a glance
///
/// | | `update(...)` fluent | `applyUpdate(...)` reflective |
/// |--- |--- |--- |
/// | Per-line type pairing | compile-time | runtime (`Constructor.newInstance`) |
/// | Field-name typo | impossible | silent no-op |
/// | Forgetting to wire a field | silent omission | automatic |
/// | Speed | ~free | ~µs reflection per call |
///
/// ## Why not MapStruct here
///
/// MapStruct's `@MappingTarget` on immutable records needs a "setter-like" hook. Three
/// routes considered and parked:
///
/// - **Lombok `@Builder` on records.** MapStruct auto-detects the builder. Rejected:
///   builders re-introduce the "forgot to set a required field, get null at construction"
///   footgun the rest of this codebase is moving away from.
/// - **Custom `AccessorNamingStrategy` SPI.** ~30 LoC implementing
///   `org.mapstruct.ap.spi.AccessorNamingStrategy` to teach MapStruct that `withX(...)`
///   is a setter for property `x`. Needs a sub-module on the annotation-processor
///   classpath (`META-INF/services` registration). Deferred; revisit if MapStruct
///   integration becomes high-value.
/// - **immutables.org `@Value.Immutable`.** Replaces records with a code-generated value
///   type that MapStruct recognises natively. Too invasive — would force a different
///   modelling primitive across the codebase.
public final class Records {
  private Records() {
  }

  // ────────────────────────────────────────────────────────────────────────────
  // Strategy 1: fluent updater
  // ────────────────────────────────────────────────────────────────────────────

  /// Start a fluent partial update. Pair non-null inputs with their @With setter.
  public static <T> Updater<T> update(T base) {
    return new Updater<>(base);
  }

  /// Fluent partial-update builder. Each `with(value, wither)` pair is compile-time
  /// type-checked. Null `value` is a no-op.
  public static final class Updater<T> {
    private T value;

    private Updater(T value) {
      this.value = value;
    }

    /// Apply `wither` to the running value if `input` is non-null; otherwise a no-op.
    public <V> Updater<T> with(@Nullable V input, BiFunction<T, V, T> wither) {
      if (input != null)
        value = wither.apply(value, input);
      return this;
    }

    /// The record with every non-null update applied.
    public T build() {
      return value;
    }
  }

  // ────────────────────────────────────────────────────────────────────────────
  // Strategy 2: reflective record merge
  // ────────────────────────────────────────────────────────────────────────────

  /// New `T` from `existing`'s components, overridden by every non-null component on `input` matching by name
  /// *and* type — the records themselves need not match. Reflection failure throws [IllegalStateException].
  public static <T extends Record, I extends Record> T applyUpdate(T existing, I input) {
    var existingClass = existing.getClass();

    Map<String, Object> overrides = new HashMap<>();
    for (var ic : input.getClass().getRecordComponents()) {
      try {
        var v = ic.getAccessor().invoke(input);
        if (v != null)
          overrides.put(ic.getName(), v);
      } catch (ReflectiveOperationException e) {
        throw new IllegalStateException("read input." + ic.getName(), e);
      }
    }

    var components = existingClass.getRecordComponents();
    var args = new Object[components.length];
    var types = new Class<?>[components.length];
    for (int i = 0; i < components.length; i++) {
      var c = components[i];
      types[i] = c.getType();
      try {
        args[i] = overrides.containsKey(c.getName())
            ? overrides.get(c.getName())
            : c.getAccessor().invoke(existing);
      } catch (ReflectiveOperationException e) {
        throw new IllegalStateException("read existing." + c.getName(), e);
      }
    }

    try {
      @SuppressWarnings("unchecked")
      Constructor<T> ctor = (Constructor<T>) existingClass.getDeclaredConstructor(types);
      return ctor.newInstance(args);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("construct " + existingClass.getSimpleName(), e);
    }
  }
}
