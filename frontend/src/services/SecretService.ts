import type { Rpc } from "@/graphs/ApplicationGraph";
import type { ObjectId } from "@/rpc/runtime";
import type { SecretCreateInput, SecretRotateInput } from "@/rpc/types";

/// Workspace secret writes: each sends its mutation, then refreshes the secret list.
export class SecretService {
  constructor(private readonly rpc: Rpc) {}

  async create(input: SecretCreateInput): Promise<void> {
    await this.rpc.secrets.create.mutate(input);
    await this.rpc.secrets.list.invalidate();
  }

  async rotate(input: SecretRotateInput): Promise<void> {
    await this.rpc.secrets.rotate.mutate(input);
    await this.rpc.secrets.list.invalidate();
  }

  async delete(id: ObjectId): Promise<void> {
    await this.rpc.secrets.delete.mutate({ id });
    await this.rpc.secrets.list.invalidate();
  }
}
