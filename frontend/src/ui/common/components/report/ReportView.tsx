import { Alert, Center, Loader, Stack, Title } from "@mantine/core";
import { useReport } from "@/hooks/reports";
import type { ObjectId } from "@/rpc/runtime";
import { Blocks } from "./Blocks";

/// A saved report, rendered from its upload id: the title, then its blocks.
export function ReportView(p: { uploadId: ObjectId }) {
  const q = useReport(p.uploadId);
  if (q.isPending) {
    return (
      <Center h={240}>
        <Loader />
      </Center>
    );
  }
  if (q.isError) {
    return (
      <Alert color="red" title="Failed to load the report">
        {q.error.message}
      </Alert>
    );
  }
  const { report, file } = q.data;
  return (
    <Stack gap="lg">
      {report.title && <Title order={3}>{report.title}</Title>}
      <Blocks blocks={report.blocks} file={file} />
    </Stack>
  );
}
