import { Anchor } from "@mantine/core";
import type { FormattedValue } from "./metadataDisplay";

/// A displayed metadata value — a link when it has one, else its text (as `displayValue` shaped it).
export function MetadataValue(p: { value: FormattedValue }) {
  const { value } = p;
  return value.href ? (
    <Anchor href={value.href} rel="noreferrer" size="sm" target="_blank">
      {value.text}
    </Anchor>
  ) : (
    value.text
  );
}
