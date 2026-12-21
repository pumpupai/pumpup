import { Observable } from "react-obsidian";

/// The project chat's message box, as other parts of the UI see it.
export class ChatComposer {
  /// The box has focus — on a phone, the keyboard is up, so the shell hides its bottom bar.
  readonly focused = new Observable(false);
  /// A message another page leaves in a project's chat box (the Inbox's "Discuss in chat"); the chat takes it on open.
  readonly draft = new Observable<{ projectId: string; text: string } | null>(null);

  setFocused(focused: boolean): void {
    this.focused.value = focused;
  }
}
