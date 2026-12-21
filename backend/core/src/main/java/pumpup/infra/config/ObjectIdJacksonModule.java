package pumpup.infra.config;

import org.bson.types.ObjectId;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.Version;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

/// JSON binding for Mongo `ObjectId`: scalar 24-character hexadecimal string on every wire. Registered through
/// `META-INF/services/tools.jackson.databind.JacksonModule`, not as a bean.
public class ObjectIdJacksonModule extends SimpleModule {

  /// Register the shared serializer and deserializer with any Jackson mapper that loads this module.
  public ObjectIdJacksonModule() {
    super("ObjectIdJacksonModule", Version.unknownVersion());
    addSerializer(ObjectId.class, new Serializer());
    addDeserializer(ObjectId.class, new Deserializer());
  }

  private static final class Serializer extends ValueSerializer<ObjectId> {

    /// Preserve Mongo's canonical hexadecimal representation on the wire.
    @Override
    public void serialize(ObjectId value, JsonGenerator gen, SerializationContext ctx) {
      gen.writeString(value.toHexString());
    }
  }

  private static final class Deserializer extends ValueDeserializer<ObjectId> {

    /// Let `ObjectId` validate the inbound hexadecimal representation.
    @Override
    public ObjectId deserialize(JsonParser p, DeserializationContext ctx) {
      return new ObjectId(p.getString());
    }
  }
}
