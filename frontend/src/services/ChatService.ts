import type { Rpc } from "@/graphs/ApplicationGraph";
import type { ObjectId } from "@/rpc/runtime";

/// Chat writes beside sending a message (which `ChatTurns` owns).
export class ChatService {
  constructor(private readonly rpc: Rpc) {}

  /// Stops this user's running turn in the project's chat; its stream ends and the history keeps what it saved.
  async stop(projectId: ObjectId): Promise<void> {
    await this.rpc.assistant.stop.mutate({ projectId });
  }
}
