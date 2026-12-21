package pumpup.infra.ai;

import module java.base;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/// The schema rewrite alone: `$defs` references resolved at any depth, `null` values dropped, `type` arrays made a
/// single type or `anyOf`, a clean schema kept.
class GeminiSafeToolCallbackTest {

  static final JsonMapper JSON = JsonMapper.shared();

  /// References in properties, array items and inside a definition all become the definition itself.
  @Test
  void resolvesNestedReferences() {
    var schema = """
        {"type":"object","properties":{
          "to":{"$ref":"#/$defs/Address"},
          "cc":{"type":"array","items":{"$ref":"#/$defs/Address"}}},
         "$defs":{
          "Address":{"type":"object","properties":{"email":{"type":"string"},"label":{"$ref":"#/$defs/Label"}}},
          "Label":{"type":"string","enum":["work","home"]}}}""";
    var address = """
        {"type":"object","properties":{"email":{"type":"string"},"label":{"type":"string","enum":["work","home"]}}}""";
    var expected = """
        {"type":"object","properties":{"to":%1$s,"cc":{"type":"array","items":%1$s}}}""".formatted(address);

    var safe = GeminiSafeToolCallback.mkSafeSchema(schema);

    assertEquals(JSON.readTree(expected), JSON.readTree(safe));
  }

  /// Attio's shape: a nested `"default": null`, also inside array items and a definition.
  @Test
  void dropsNullValuesAtAnyDepth() {
    var schema = """
        {"type":"object","properties":{
          "query":{"type":"string","default":null},
          "tags":{"type":"array","items":{"type":"string","default":null}},
          "owner":{"$ref":"#/$defs/Owner"}},
         "$defs":{"Owner":{"type":"string","default":null}}}""";
    var expected = """
        {"type":"object","properties":{
          "query":{"type":"string"},
          "tags":{"type":"array","items":{"type":"string"}},
          "owner":{"type":"string"}}}""";

    var safe = GeminiSafeToolCallback.mkSafeSchema(schema);

    assertEquals(JSON.readTree(expected), JSON.readTree(safe));
  }

  /// GitHub's `issue_fields[].value` shape: a `type` array of several types becomes `anyOf`.
  @Test
  void splitsTypeArraysIntoAnyOf() {
    var schema = """
        {"type":"object","properties":{
          "value":{"type":["string","number","boolean"],"description":"the value"},
          "type":{"type":"string"}}}""";
    var expected = """
        {"type":"object","properties":{
          "value":{"anyOf":[{"type":"string"},{"type":"number"},{"type":"boolean"}],"description":"the value"},
          "type":{"type":"string"}}}""";

    var safe = GeminiSafeToolCallback.mkSafeSchema(schema);

    assertEquals(JSON.readTree(expected), JSON.readTree(safe));
  }

  /// HeyReach's `leads[].identifiers` shape: one type plus `"null"` stays `type`, so `items` is never beside `anyOf`.
  @Test
  void keepsASingleNullableTypeAsType() {
    var schema = """
        {"type":"object","properties":{"identifiers":{"type":["array","null"],"items":{"type":"string"}}}}""";
    var expected = """
        {"type":"object","properties":{"identifiers":{"type":"array","nullable":true,"items":{"type":"string"}}}}""";

    var safe = GeminiSafeToolCallback.mkSafeSchema(schema);

    assertEquals(JSON.readTree(expected), JSON.readTree(safe));
  }

  @Test
  void keepsACleanSchema() {
    var schema = """
        {"type":"object","properties":{"query":{"type":"string"}}}""";

    assertEquals(JSON.readTree(schema), JSON.readTree(GeminiSafeToolCallback.mkSafeSchema(schema)));
  }
}
