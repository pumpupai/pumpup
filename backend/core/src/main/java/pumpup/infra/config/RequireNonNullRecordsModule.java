package pumpup.infra.config;

import module java.base;

import lombok.SneakyThrows;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.module.SimpleModule;

/// Runtime enforcement of JSpecify non-null record components on the JSON wire (SPA RPC), via the
/// [JspecifyNullability] predicate — so a hand-written body can't slip a null into a non-`@Nullable` field.
/// Deser-time only — internal construction + Mongo read-back are covered by NullAway, not Jackson.
// registered through `META-INF/services/tools.jackson.databind.JacksonModule`, not as a bean
public final class RequireNonNullRecordsModule extends SimpleModule {

  public RequireNonNullRecordsModule() {
    super("RequireNonNullRecords");
    setDeserializerModifier(new NonNullModifier());
  }

  /// Wraps each `@NullMarked` pumpup record's deserializer with a post-bind null check over its required
  /// components' accessors — resolved once per type (then cached with the deserializer), never per request.
  private static final class NonNullModifier extends ValueDeserializerModifier {
    /// Wraps the delegate for a `@NullMarked` pumpup record type; returns it unchanged for anything else.
    @Override
    public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config,
        BeanDescription.Supplier beanDescRef, ValueDeserializer<?> deserializer) {
      var raw = beanDescRef.getType().getRawClass();
      if (!raw.isRecord() || !raw.getPackageName().startsWith("pumpup") || !JspecifyNullability.isNullMarked(raw))
        return deserializer;
      var required = Arrays.stream(raw.getRecordComponents())
          .filter(rc -> !rc.getType().isPrimitive()) // a primitive component can never hold null
          .filter(JspecifyNullability::isRequired)
          .map(rc -> {
            var accessor = rc.getAccessor();
            accessor.setAccessible(true); // non-public records (e.g. a service's nested record) invoked cross-package
            return accessor;
          })
          .toList();
      return required.isEmpty() ? deserializer : new NonNullRecordDeserializer(deserializer, required);
    }
  }

  /// Delegating guard: bind via the real deserializer, then reject the first required accessor returning null
  /// as a [DeserializationContext] input mismatch → `HttpMessageNotReadableException` → 400.
  private static final class NonNullRecordDeserializer extends DelegatingDeserializer {
    private final List<Method> required;

    NonNullRecordDeserializer(ValueDeserializer<?> delegate, List<Method> required) {
      super(delegate);
      this.required = required;
    }

    /// Jackson's copy hook for a contextual variant of the delegate — carries the required-accessor list along.
    @Override
    protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> delegate) {
      return new NonNullRecordDeserializer(delegate, required);
    }

    /// Delegate the bind, then fail as a 400 input mismatch if any required accessor comes back null.
    @Override
    @SneakyThrows
    public Object deserialize(JsonParser p, DeserializationContext ctxt) {
      var value = super.deserialize(p, ctxt);
      for (var accessor : required)
        if (accessor.invoke(value) == null)
          return ctxt.reportInputMismatch(this, "%s must not be null".formatted(accessor.getName()));
      return value;
    }
  }
}
