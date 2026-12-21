import { isJSONString } from "@mantine/form";
import * as R from "remeda";

/// `@mantine/form` validator for a `JsonInput`'s value: parseable JSON *and* a plain object — the bags
/// on the wire are `Record<string, unknown>`, and the RPC map walker would index-key a string or array.
export function isJsonObject(error: string) {
  return (value: string) => isJSONString(error)(value) ?? (R.isPlainObject(JSON.parse(value)) ? null : error);
}
