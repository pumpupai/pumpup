import { Box, type MantineColor } from "@mantine/core";

/// A small status/step indicator dot — a filled circle in the given colour's shade-6.
export function Dot(p: { color: MantineColor }) {
  return <Box bdrs="xl" bg={`${p.color}.6`} flex="0 0 auto" h={8} w={8} />;
}
