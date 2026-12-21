import { notifications } from "@mantine/notifications";
import { Observable } from "react-obsidian";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { backendConfig } from "@/infra/backend";
import type { ObjectId } from "@/rpc/runtime";
import type { Attachment, ChatLine, ToolCalled } from "@/rpc/types";
import { absolute } from "@/ui/common/time";

/// One running turn: the lines this tab has seen since its send (from the `Sent` line) or its attach.
export type ChatTurn = { lines: ChatLine[] };

/// One line of the chat: a person's message with its files' names, a reply, or a tool call (its reason, the tool name
/// dimmed). `author` names who sent a message; `at` is when a message or reply came, "" on the other lines.
export type ChatRow = {
  key: string;
  from: "sent" | "reply" | "tool";
  text: string;
  tool: string;
  files: string[];
  author: string;
  at: string;
};

/// A chat's procedures: `assistant`.
type ChatEndpoint = { send: Rpc["assistant"]["send"]; history: Pick<Rpc["assistant"]["history"], "invalidate"> };

/// The chat turns running in this tab, by project id. They live outside the chat page; a dropped stream reconnects.
export class ChatTurns {
  readonly running = new Observable<ReadonlyMap<ObjectId, ChatTurn>>(new Map());
  /// The projects whose last turn ended since their chat was last open in this tab; the sidebar's Chat link shows a dot.
  readonly unread = new Observable<ReadonlySet<ObjectId>>(new Set());

  constructor(private readonly chat: ChatEndpoint) {}

  /// Sends `text` and its uploaded files to the project's chat and follows the turn until its reply or failure is in the history.
  send(projectId: ObjectId, text: string, files: Attachment[] = []): void {
    const { userId, name } = backendConfig.systemInfo;
    const sent: ChatLine = {
      type: "Sent",
      author: { userId, name },
      text,
      files: files.map((f) => f.label),
      at: Temporal.Now.instant(),
    };
    this.put(projectId, { lines: [sent] });
    this.follow(projectId, crypto.randomUUID(), text, files);
  }

  /// The project's chat is open: its reply has been seen.
  markRead(projectId: ObjectId): void {
    if (this.unread.value.has(projectId)) {
      const unread = new Set(this.unread.value);
      unread.delete(projectId);
      this.unread.value = unread;
    }
  }

  /// Follows a turn this tab did not send, after a reload or from another device; the history holds its lines so far.
  attach(projectId: ObjectId, turnId: string, text: string): void {
    if (!this.running.value.has(projectId)) {
      this.put(projectId, { lines: [] });
      // the server claimed the turn's files as it started
      this.follow(projectId, turnId, text, []);
    }
  }

  /// The turn's lines until its last one. The runtime's retry and a reconnect after a close send the same turn id.
  private follow(projectId: ObjectId, turnId: string, text: string, files: Attachment[]) {
    const abort = this.chat.send.subscribe(
      { projectId: projectId, turnId, text, files },
      {
        onEvent: (line) =>
          line.type === "ToolCalled" ? this.append(projectId, line) : this.finish(projectId, line, abort),
        // a server shutdown closes the stream before its last line; finish's abort ends it with no close
        onClose: () => this.follow(projectId, turnId, text, files),
      },
    );
  }

  private append(projectId: ObjectId, line: ToolCalled) {
    const turn = this.running.value.get(projectId);
    if (turn) {
      this.put(projectId, { ...turn, lines: [...turn.lines, line] });
    }
  }

  /// The reply is not appended: the turn's lines go only once the refetched history carries it.
  private async finish(projectId: ObjectId, end: ChatLine, abort: () => void) {
    abort();
    if (end.type === "Failed") {
      // stays until closed: a failed turn can follow minutes of waiting
      notifications.show({ color: "red", message: end.message, autoClose: false });
    }
    await this.chat.history.invalidate({ projectId: projectId });
    const running = new Map(this.running.value);
    running.delete(projectId);
    this.running.value = running;
    // an open chat page marks it read at once
    this.unread.value = new Set(this.unread.value).add(projectId);
  }

  private put(projectId: ObjectId, turn: ChatTurn) {
    this.running.value = new Map(this.running.value).set(projectId, turn);
  }
}

/// The rows of the history, then of the turn's lines it does not hold yet.
export function mkChatRows(history: ChatLine[], turn: ChatLine[]): ChatRow[] {
  return mkChatLines(history, turn).map((line, i) => mkRow(`${i}`, line));
}

function mkRow(key: string, line: ChatLine): ChatRow {
  switch (line.type) {
    case "Sent":
      return {
        key,
        from: "sent",
        text: line.text,
        tool: "",
        files: line.files,
        author: line.author.name,
        at: absolute(line.at.toString()),
      };
    case "ToolCalled":
      return { key, from: "tool", text: line.reason, tool: line.name, files: [], author: "", at: "" };
    case "Replied":
      return { key, from: "reply", text: line.text, tool: "", files: [], author: "", at: absolute(line.at.toString()) };
    case "Failed":
      return { key, from: "reply", text: line.message, tool: "", files: [], author: "", at: "" };
    case "Stopped":
      return { key, from: "reply", text: "Stopped", tool: "", files: [], author: "", at: "" };
  }
}

/// The history, then the turn's lines it does not hold yet: the server saves a turn's lines while it runs.
export function mkChatLines(history: ChatLine[], turn: ChatLine[]): ChatLine[] {
  const ks = R.range(0, Math.min(history.length, turn.length) + 1);
  const saved = R.findLast(ks, isSaved) ?? 0;
  return [...history, ...turn.slice(saved)];

  /// Whether the history ends with the turn's first `k` lines.
  function isSaved(k: number) {
    return R.isDeepEqual(history.slice(history.length - k).map(mkMatchable), turn.slice(0, k).map(mkMatchable));
  }
}

/// A line as the history and the turn both have it: this tab's `Sent` carries its own clock and its own copy of the name.
function mkMatchable(line: ChatLine) {
  return line.type === "Sent" ? { text: line.text, files: line.files, userId: line.author.userId } : line;
}
