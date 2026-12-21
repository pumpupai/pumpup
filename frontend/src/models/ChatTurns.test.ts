// Node has no native Temporal; the app loads the same polyfill in main.tsx
import "temporal-polyfill/global";
import { notifications } from "@mantine/notifications";
import { rpc } from "@/rpc/client";
import { objectId } from "@/rpc/runtime";
import type { ChatLine } from "@/rpc/types";
import { ChatTurns, mkChatLines } from "./ChatTurns";

vi.mock("@/rpc/client", () => ({
  rpc: { assistant: { send: { subscribe: vi.fn() }, history: { invalidate: vi.fn() } } },
}));
vi.mock("@mantine/notifications", () => ({ notifications: { show: vi.fn() } }));
vi.mock("@/infra/backend", () => ({
  backendConfig: { systemInfo: { userId: "65f000000000000000000009", name: "Me User" } },
}));

const projectId = objectId("65f000000000000000000001");
const me = { userId: objectId("65f000000000000000000009"), name: "Me User" };
const abort = vi.fn();
let handlers: { onEvent: (line: ChatLine) => void; onClose: () => void };

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(rpc.assistant.send.subscribe).mockImplementation((_input, h) => {
    handlers = h as typeof handlers;
    return abort;
  });
  vi.mocked(rpc.assistant.history.invalidate).mockResolvedValue(undefined);
});

describe("ChatTurns", () => {
  it("appends tool calls to the running turn", () => {
    const turns = new ChatTurns(rpc.assistant);
    turns.send(projectId, "hi");
    handlers.onEvent({ type: "ToolCalled", name: "updateProject", reason: "Naming the project" });
    expect(turns.running.value.get(projectId)?.lines).toEqual([
      { type: "Sent", author: me, text: "hi", files: [], at: expect.any(Temporal.Instant) },
      { type: "ToolCalled", name: "updateProject", reason: "Naming the project" },
    ]);
    expect(abort).not.toHaveBeenCalled();
  });

  it("on the reply aborts the stream, refetches the history, then drops the turn", async () => {
    const turns = new ChatTurns(rpc.assistant);
    turns.send(projectId, "hi");
    handlers.onEvent({ type: "Replied", text: "hello", at: Temporal.Now.instant() });
    expect(abort).toHaveBeenCalledOnce();
    expect(rpc.assistant.history.invalidate).toHaveBeenCalledWith({ projectId: projectId });
    await vi.waitFor(() => expect(turns.running.value.has(projectId)).toBe(false));
  });

  it("sends a turn id and leaves a dropped stream to the runtime's reconnect", () => {
    const turns = new ChatTurns(rpc.assistant);
    turns.send(projectId, "hi");
    expect(rpc.assistant.send.subscribe).toHaveBeenCalledWith(
      { projectId: projectId, turnId: expect.any(String), text: "hi", files: [] },
      expect.anything(),
    );
    expect(handlers).not.toHaveProperty("onError");
    expect(turns.running.value.has(projectId)).toBe(true);
  });

  it("sends the files and shows their names on the sent line", () => {
    const turns = new ChatTurns(rpc.assistant);
    const files = [{ uploadId: objectId("65f000000000000000000002"), label: "spec.md" }];
    turns.send(projectId, "hi", files);
    expect(rpc.assistant.send.subscribe).toHaveBeenCalledWith(
      { projectId: projectId, turnId: expect.any(String), text: "hi", files },
      expect.anything(),
    );
    expect(turns.running.value.get(projectId)?.lines).toEqual([
      { type: "Sent", author: me, text: "hi", files: ["spec.md"], at: expect.any(Temporal.Instant) },
    ]);
  });

  it("subscribes again with the same turn id when the stream closes before its last line", () => {
    const turns = new ChatTurns(rpc.assistant);
    turns.send(projectId, "hi");
    const [first] = vi.mocked(rpc.assistant.send.subscribe).mock.calls[0];
    handlers.onClose();
    expect(rpc.assistant.send.subscribe).toHaveBeenLastCalledWith(first, expect.anything());
    expect(turns.running.value.has(projectId)).toBe(true);
  });

  it("attaches to a turn it did not send, unless it already follows one on the project", () => {
    const turns = new ChatTurns(rpc.assistant);
    turns.attach(projectId, "turn-1", "hi");
    turns.attach(projectId, "turn-2", "hi");
    expect(rpc.assistant.send.subscribe).toHaveBeenCalledOnce();
    expect(rpc.assistant.send.subscribe).toHaveBeenCalledWith(
      { projectId: projectId, turnId: "turn-1", text: "hi", files: [] },
      expect.anything(),
    );
    expect(turns.running.value.get(projectId)?.lines).toEqual([]);
  });

  it("on a failed line shows the server's message", () => {
    const turns = new ChatTurns(rpc.assistant);
    turns.send(projectId, "hi");
    handlers.onEvent({ type: "Failed", message: "The chat failed" });
    expect(notifications.show).toHaveBeenCalledWith(expect.objectContaining({ message: "The chat failed" }));
  });
});

describe("mkChatLines", () => {
  const sent: ChatLine = {
    type: "Sent",
    author: me,
    text: "hi",
    files: [],
    at: Temporal.Instant.from("2026-11-16T10:00:00Z"),
  };
  const tool: ChatLine = { type: "ToolCalled", name: "listRuns", reason: "Reading the runs" };
  const old: ChatLine = { type: "Replied", text: "earlier", at: Temporal.Instant.from("2026-11-16T09:00:00Z") };

  it("shows the turn after the history", () => {
    expect(mkChatLines([old], [sent, tool])).toEqual([old, sent, tool]);
  });

  it("shows the lines the server already saved from the running turn once", () => {
    expect(mkChatLines([old, sent, tool], [sent, tool])).toEqual([old, sent, tool]);
    expect(mkChatLines([old, sent], [sent, tool])).toEqual([old, sent, tool]);
  });

  it("matches this tab's sent line to the saved one by its text and sender, not its time", () => {
    const local: ChatLine = { ...sent, at: Temporal.Instant.from("2026-11-16T10:00:01Z") };
    expect(mkChatLines([old, sent, tool], [local, tool])).toEqual([old, sent, tool]);
  });
});
