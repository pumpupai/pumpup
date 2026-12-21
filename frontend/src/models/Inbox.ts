import { Observable } from "react-obsidian";
import type { ObjectId } from "@/rpc/runtime";

/// The Inbox's state that outlives its page.
export class Inbox {
  /// The run whose request this tab last answered — the Inbox moves on only after an answer given here, not when
  /// someone else resolves the request it shows. The run, not the request: the answer drops the request from the
  /// run's open requests, so the Inbox can no longer look it up.
  readonly answeredHere = new Observable<ObjectId | null>(null);
}
