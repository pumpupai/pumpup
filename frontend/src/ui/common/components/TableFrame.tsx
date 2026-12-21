import { Paper } from "@mantine/core";
import type { ReactNode } from "react";

/// Rounds bordered tables to the app's card radius. A collapsed-border `<table>` can't round its
/// own corners, so we clip them with an overflow-hidden frame — wrap a borderless `<Table>`.
export function TableFrame(p: { children: ReactNode }) {
  return (
    <Paper radius="md" style={{ overflow: "hidden" }} variant="surface">
      {p.children}
    </Paper>
  );
}
