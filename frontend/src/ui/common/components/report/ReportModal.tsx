import { Center, Loader, Modal } from "@mantine/core";
import { Suspense } from "react";
import { lazyNamed } from "@/common/lazyNamed";
import type { ObjectId } from "@/rpc/runtime";

const ReportView = lazyNamed(() => import("./ReportView"), "ReportView");

/// A report in a large modal; the renderer code loads on first open.
export function ReportModal(p: { uploadId: ObjectId | null; title: string; onClose: () => void }) {
  return (
    <Modal onClose={p.onClose} opened={p.uploadId !== null} size="70rem" title={p.title}>
      <Suspense
        fallback={
          <Center h={240}>
            <Loader />
          </Center>
        }
      >
        {p.uploadId && <ReportView uploadId={p.uploadId} />}
      </Suspense>
    </Modal>
  );
}
