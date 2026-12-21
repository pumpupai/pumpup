package pumpup.infra.config;

import module java.base;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/// Global JSON wire conventions for both HTTP surfaces (agent REST + SPA RPC): camelCase fields and
/// UPPER_SNAKE enum values are Jackson defaults; this only makes absent/null collections deserialize empty
/// and rejects null elements inside them.
@Configuration
public class JacksonConfig {

  /// Coerce absent/null JSON collections + maps to empty on the auto-built mapper (scalars stay null) —
  /// replaces per-field `@JsonSetter(nulls = AS_EMPTY)` — and fail on a null element/value inside one, the
  /// container counterpart of [RequireNonNullRecordsModule]. Augments Spring Boot's mapper, keeping its modules.
  @Bean
  public JsonMapperBuilderCustomizer collectionsDefaultToEmptyCustomizer() {
    var asEmpty = JsonSetter.Value.construct(Nulls.AS_EMPTY, Nulls.FAIL);
    return builder -> {
      // Type overrides only reach properties; the mapper default also covers root values (`convertValue`).
      builder.changeDefaultNullHandling(v -> v.withContentNulls(Nulls.FAIL));
      builder.withConfigOverride(List.class, o -> o.setNullHandling(asEmpty));
      builder.withConfigOverride(Set.class, o -> o.setNullHandling(asEmpty));
      builder.withConfigOverride(SequencedSet.class, o -> o.setNullHandling(asEmpty));
      builder.withConfigOverride(Map.class, o -> o.setNullHandling(asEmpty));
      builder.withConfigOverride(Collection.class, o -> o.setNullHandling(asEmpty));
    };
  }

  // Our Jackson modules (`ObjectIdJacksonModule`, `RequireNonNullRecordsModule`) are not beans: they are listed in
  // `META-INF/services/tools.jackson.databind.JacksonModule`, which Boot's mapper and Spring AI's own mapper both load.
}
