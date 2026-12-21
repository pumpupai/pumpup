import type { Rpc } from "@/graphs/ApplicationGraph";
import type { DecideApprovalInput, DeclineElicitationInput, IdWrapper, ProvideElicitationInput } from "@/rpc/types";

/// Answers to a run's open request: each sends the answer, calls `onSent`, then refreshes the thread and the run lists,
/// so the new event shows and the request drops out of "open".
export class RequestService {
  constructor(private readonly rpc: Rpc) {}

  async decide(input: DecideApprovalInput, onSent: () => void): Promise<IdWrapper> {
    const r = await this.rpc.hitl.decide.mutate(input);
    onSent();
    await this.doRefresh();
    return r;
  }

  async provide(input: ProvideElicitationInput, onSent: () => void): Promise<IdWrapper> {
    const r = await this.rpc.hitl.provide.mutate(input);
    onSent();
    await this.doRefresh();
    return r;
  }

  async decline(input: DeclineElicitationInput, onSent: () => void): Promise<IdWrapper> {
    const r = await this.rpc.hitl.decline.mutate(input);
    onSent();
    await this.doRefresh();
    return r;
  }

  private doRefresh(): Promise<unknown> {
    return Promise.all([
      this.rpc.events.list.invalidate(),
      this.rpc.runs.list.invalidate(),
      this.rpc.runs.get.invalidate(),
    ]);
  }
}
