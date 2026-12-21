package pumpup.infra.config;

import module java.base;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;

/// JSpecify nullability over record components — the single source for "must this component be non-null?",
/// used by the runtime non-null deserialization guard ([RequireNonNullRecordsModule]).
public final class JspecifyNullability {
  private JspecifyNullability() {
  }

  /// Unannotated fields of `raw` are non-null by default iff the nearest `@NullMarked`/`@NullUnmarked`
  /// scope (type → enclosing → package) is marked.
  public static boolean isNullMarked(Class<?> raw) {
    for (var c = raw; c != null; c = c.getEnclosingClass()) {
      if (c.getDeclaredAnnotation(NullMarked.class) != null)
        return true;
      if (c.getDeclaredAnnotation(NullUnmarked.class) != null)
        return false;
    }
    return raw.getPackage().getDeclaredAnnotation(NullMarked.class) != null;
  }

  /// Non-nullable scalar/object ⇒ required: primitives always; `@Nullable` never; collections/maps/arrays/
  /// Optional never either — the global AS_EMPTY config tolerates their absence, so they stay optional.
  public static boolean isRequired(RecordComponent rc) {
    var t = rc.getType();
    if (t.isPrimitive())
      return true;
    if (isNullable(rc))
      return false;
    return !(Collection.class.isAssignableFrom(t) || Map.class.isAssignableFrom(t) || t.isArray()
        || Optional.class.isAssignableFrom(t));
  }

  /// Whether the component's JSpecify type-use explicitly permits null.
  public static boolean isNullable(RecordComponent rc) {
    return rc.getAnnotatedType().getDeclaredAnnotation(Nullable.class) != null;
  }
}
