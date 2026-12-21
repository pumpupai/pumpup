import { Observable } from "react-obsidian";
import type { PushState, WebPush } from "@/platform/types";

/// No-op push model on OSS (web push requires Firebase/FCM on cloud).
export class NoOpWebPush implements WebPush {
  readonly state = new Observable<PushState>("off");
}
