import type { Rpc } from "@/graphs/ApplicationGraph";
import { uploadFile } from "@/hooks/uploads";
import type { ObjectId } from "@/rpc/runtime";
import type { AgentDetail, RunCreateInput, RunDetail, RunSubmitFormInput } from "@/rpc/types";

/// A manual run's input, with its files still to upload.
export type NewRun = Omit<RunCreateInput, "agentId" | "files"> & { files: File[] };

/// Run writes: each sends its mutation, then refreshes the board.
export class RunService {
  constructor(private readonly rpc: Rpc) {}

  /// Uploads every file, then creates the run with them as input files. A failed create orphans the uploads; the
  /// sweep deletes them.
  async create(agent: AgentDetail, run: NewRun): Promise<RunDetail> {
    const files = await Promise.all(run.files.map(async (f) => ({ uploadId: await uploadFile(f), label: f.name })));
    const created = await this.rpc.runs.create.mutate({ ...run, agentId: agent.id, files });
    await Promise.all([this.rpc.runs.list.invalidate(), this.rpc.events.list.invalidate()]);
    return created;
  }

  /// Starts a run from a project form's answers.
  async submitForm(input: RunSubmitFormInput): Promise<RunDetail> {
    const run = await this.rpc.runs.submitForm.mutate(input);
    await Promise.all([this.rpc.runs.list.invalidate(), this.rpc.events.list.invalidate()]);
    return run;
  }

  /// Stops the run; `reason` is recorded on it.
  async stop(run: RunDetail, reason: string | null): Promise<RunDetail> {
    const updated = await this.rpc.runs.cancel.mutate({ id: run.id, reason });
    await this.doRefresh(run.id);
    return updated;
  }

  /// Resumes a halted run; `reason` is a note the agent reads next turn.
  async resume(run: RunDetail, reason: string | null): Promise<RunDetail> {
    const updated = await this.rpc.runs.resume.mutate({ id: run.id, reason });
    await this.doRefresh(run.id);
    return updated;
  }

  /// Deletes the run, calls `leave` and only then refreshes, so a page showing the run is left before its queries
  /// refetch and paint the not-found.
  async delete(run: RunDetail, leave: () => void): Promise<void> {
    await this.rpc.runs.delete.mutate({ id: run.id });
    leave();
    await Promise.all([this.doRefresh(run.id), this.rpc.hitl.requestDetail.invalidate()]);
  }

  /// Refetches the run's detail, every run list, and the event thread.
  private doRefresh(id: ObjectId): Promise<unknown> {
    return Promise.all([
      this.rpc.runs.get.invalidate({ id }),
      this.rpc.runs.list.invalidate(),
      this.rpc.events.list.invalidate(),
    ]);
  }
}
