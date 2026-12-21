import { Alert, Skeleton } from "@mantine/core";
import type { ReactNode } from "react";
import { type Dataset, type LoadedReport, ROW_CAP, useDataset } from "@/hooks/reports";

export type DatasetRows = Extract<Dataset, { rows: unknown }>;
/// Looks up a dataset or image by its name in `report.files`.
export type FileLookup = LoadedReport["file"];

/// Loads a block's dataset and renders `children` with its rows; a missing, failed or too-large dataset shows on the block.
export function WithDataset(p: { name: string; file: FileLookup; children: (d: DatasetRows) => ReactNode }) {
  const upload = p.file(p.name);
  const q = useDataset(upload);
  if (!upload) {
    return <BlockError>Unknown dataset "{p.name}"</BlockError>;
  }
  if (q.isPending) {
    return <Skeleton h={240} radius="md" />;
  }
  if (q.isError) {
    return <BlockError>{q.error.message}</BlockError>;
  }
  if ("tooLarge" in q.data) {
    return (
      <BlockError>
        {q.data.tooLarge.toLocaleString()} rows: over the {ROW_CAP.toLocaleString()}-row limit
      </BlockError>
    );
  }
  return p.children(q.data);
}

/// A failure shown in place of one block.
export function BlockError(p: { children: ReactNode }) {
  return (
    <Alert color="red" variant="light">
      {p.children}
    </Alert>
  );
}
