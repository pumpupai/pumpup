import {
  ActionIcon,
  Box,
  Button,
  CloseButton,
  FileButton,
  Flex,
  Group,
  Loader,
  Paper,
  Pill,
  Stack,
  Text,
  Textarea,
  Transition,
  useMatches,
} from "@mantine/core";
import type { UseFormReturnType } from "@mantine/form";
import { getHotkeyHandler } from "@mantine/hooks";
import { ArrowUp, FileText, Paperclip, Square } from "lucide-react";
import { type FocusEvent, type FormEvent, useEffect, useRef } from "react";
import { CHAT_ACCEPT } from "@/hooks/uploads";
import type { ChatRow } from "@/models/ChatTurns";
import { MarkdownDocument } from "@/ui/common/components/MarkdownDocument";
import classes from "./Chat.module.css";

/// The chat's column width — a readable line, centred on a wide page.
export const CHAT_WIDTH = 960;

/// A sent message's bubble: a shade darker than the shell ground, in both schemes.
const SENT_BG = "light-dark(var(--mantine-color-paper-3), var(--mantine-color-dark-5))";

/// The scrolling lines, anchored to the bottom like a messaging app and fading out into the message box.
export function ChatLines(p: { rows: ChatRow[]; busy: boolean }) {
  return (
    // A reversed column starts scrolled to its end and stays there as lines arrive or grow, with no script: a short
    // conversation sits on the message box, so on iOS, where the keyboard scrolls the page up, what goes out of view is
    // the empty space above it. A plain column, not a ScrollArea, whose inner wrapper would size to its content.
    <Flex className={classes.lines} direction="column-reverse" flex={1} mih={0}>
      <Stack gap="md" maw={CHAT_WIDTH} mx="auto" pb="xl" pt="md" px="md" w="100%">
        {p.rows.map((row) => (
          <ChatLine key={row.key} row={row} />
        ))}
        {p.busy && <Loader size="sm" type="dots" />}
      </Stack>
    </Flex>
  );
}

/// A tool call as a quiet line, a sent message as a bubble on the right over its author and time, a reply as plain
/// text over its time.
function ChatLine(p: { row: ChatRow }) {
  const { row } = p;
  if (row.from === "tool") {
    return (
      <Text c="dimmed" size="sm">
        {row.text}{" "}
        <Text c="dimmed" ff="monospace" opacity={0.7} size="xs" span>
          {row.tool}
        </Text>
      </Text>
    );
  }
  if (row.from === "sent") {
    return (
      <Stack align="flex-end" gap={4}>
        <Paper bg={SENT_BG} maw="85%" px="md" py="xs" radius="lg">
          <MarkdownDocument>{row.text}</MarkdownDocument>
          {row.files.length > 0 && (
            <Group gap="xs" pb="xs" pt="sm">
              {row.files.map((name) => (
                <Pill key={name} size="md">
                  <FileName name={name} />
                </Pill>
              ))}
            </Group>
          )}
        </Paper>
        <Text c="dimmed" size="xs">
          {row.author} · {row.at}
        </Text>
      </Stack>
    );
  }
  return (
    <Stack gap={4}>
      <MarkdownDocument>{row.text}</MarkdownDocument>
      {row.at && (
        <Text c="dimmed" size="xs">
          {row.at}
        </Text>
      )}
    </Stack>
  );
}

/// A file's name after a file icon, inside a pill.
function FileName(p: { name: string }) {
  return (
    <Group component="span" gap={4} wrap="nowrap">
      <FileText size={14} />
      {p.name}
    </Group>
  );
}

type ChatForm = UseFormReturnType<{ text: string }>;

/// The files picked for the next message, each removable, and the picker's callback.
type ChatAttach = { files: { key: string; name: string; onRemove: () => void }[]; onPick: (files: File[]) => void };

type InputProps = {
  form: ChatForm;
  busy: boolean;
  onSubmit: ReturnType<ChatForm["onSubmit"]>;
  /// The box gains or loses focus, or unmounts (false).
  onFocusChange: (focused: boolean) => void;
  attach?: ChatAttach;
  /// Stops the running turn; given, the send button is a stop button instead.
  onStop?: () => void;
  /// The box's hint while empty; "Message" when not given.
  placeholder?: string;
};

/// The message box, ChatGPT-style: the send button sits in it; Enter sends unless a turn runs. With `attach`, a
/// paperclip picks files, shown above the text. With `onStop`, a stop button replaces the send button.
export function ChatInput(p: InputProps) {
  const { form } = p;
  const text = useRef<HTMLTextAreaElement>(null);
  const resetPicker = useRef<() => void>(null);
  const input = form.getInputProps("text");
  // Read before the first render, so autoFocus — applied only on mount — sees the real width; a phone skips it, or
  // the keyboard would rise unasked.
  const desktop = useMatches({ base: false, sm: true }, { getInitialValueInEffect: false });
  // Unmounting with focus fires no blur, so leaving the chat clears the flag here.
  // biome-ignore lint/correctness/useExhaustiveDependencies: runs only on unmount
  useEffect(() => () => p.onFocusChange(false), []);

  /// While the text has focus a phone's keyboard is up, so the bottom bar steps aside.
  function onFocus(e: FocusEvent<HTMLTextAreaElement>) {
    input.onFocus?.(e);
    p.onFocusChange(true);
  }

  function onBlur(e: FocusEvent<HTMLTextAreaElement>) {
    input.onBlur?.(e);
    p.onFocusChange(false);
  }

  /// Sends, and on a phone lets go of the text, so the keyboard closes and focus always means the keyboard is up.
  function submit(e?: FormEvent<HTMLFormElement>) {
    p.onSubmit(e);
    if (!desktop) {
      text.current?.blur();
    }
  }

  /// Clears the picker after each pick, so picking a removed file again still fires.
  function onPick(files: File[]) {
    p.attach?.onPick(files);
    resetPicker.current?.();
  }

  function onEnter() {
    if (!p.busy) {
      submit();
    }
  }

  return (
    <Box component="form" maw={CHAT_WIDTH} mx="auto" noValidate onSubmit={submit} w="100%">
      {/* The Paper lifts the box off the page; 16px text (size md), so iOS does not zoom in on focus. */}
      <Paper radius="lg" shadow="sm">
        {p.attach && p.attach.files.length > 0 && (
          <Group gap="xs" pb="xs" pt="md" px="lg">
            {p.attach.files.map((f) => (
              <Pill key={f.key} onRemove={f.onRemove} size="md" withRemoveButton>
                <FileName name={f.name} />
              </Pill>
            ))}
          </Group>
        )}
        <Textarea
          aria-label="Message"
          autoFocus={desktop}
          autosize
          classNames={{ input: classes.input, section: classes.sendSection }}
          key={form.key("text")}
          maxRows={8}
          minRows={1}
          placeholder={p.placeholder ?? "Message"}
          radius="lg"
          ref={text}
          rightSection={
            <Group gap={4} wrap="nowrap">
              {p.attach && (
                <FileButton accept={CHAT_ACCEPT} multiple onChange={onPick} resetRef={resetPicker}>
                  {(props) => (
                    <ActionIcon
                      {...props}
                      aria-label="Attach files"
                      color="gray"
                      radius="xl"
                      size="lg"
                      variant="subtle"
                    >
                      <Paperclip size={18} />
                    </ActionIcon>
                  )}
                </FileButton>
              )}
              {/* Pressing it keeps the focus in the text until the send, so the bar can't return mid-tap and move it. */}
              {p.onStop ? (
                <ActionIcon aria-label="Stop" onClick={p.onStop} radius="xl" size="lg">
                  <Square fill="currentColor" size={14} />
                </ActionIcon>
              ) : (
                <ActionIcon
                  aria-label="Send"
                  loading={p.busy}
                  onMouseDown={(e) => e.preventDefault()}
                  radius="xl"
                  size="lg"
                  type="submit"
                >
                  <ArrowUp size={18} />
                </ActionIcon>
              )}
            </Group>
          }
          rightSectionPointerEvents="all"
          rightSectionWidth={p.attach ? 94 : 56}
          size="md"
          {...input}
          onBlur={onBlur}
          onFocus={onFocus}
          onKeyDown={getHotkeyHandler([["Enter", onEnter]])}
        />
      </Paper>
    </Box>
  );
}

/// One starter message: its text and the click that sends it.
export type ChatSuggestion = { text: string; onSend: () => void };

/// The message box with a tray of starter messages on top of it, inset by its rounding, so the starters read as offers
/// for the box. The tray slides down into the box as it goes; its x calls `onHide`.
export function ChatDock(p: {
  suggestions: ChatSuggestion[];
  suggestionsOpen: boolean;
  onHide: () => void;
  children: React.ReactNode;
}) {
  return (
    <Box pb="lg" pt="xs" px="md">
      <Transition duration={200} mounted={p.suggestionsOpen} transition="slide-up">
        {(style) => (
          <Box maw={CHAT_WIDTH} mt="-md" mx="auto" px="md" style={style}>
            <Paper className={classes.tray} px="md" py="sm" radius="lg" variant="surface">
              <Group gap="xs" wrap="nowrap">
                <Group flex={1} gap="xs">
                  {p.suggestions.map((s) => (
                    <Button
                      // Off while the tray slides away, so a second click can't send twice.
                      disabled={!p.suggestionsOpen}
                      fw={400}
                      key={s.text}
                      onClick={s.onSend}
                      radius="xl"
                      size="xs"
                      variant="default"
                    >
                      {s.text}
                    </Button>
                  ))}
                </Group>
                <CloseButton aria-label="Hide suggestions" c="dimmed" onClick={p.onHide} size="xs" />
              </Group>
            </Paper>
          </Box>
        )}
      </Transition>
      {/* Above the tray, so the tray slides in behind it. */}
      <Box className={classes.composerBox} pos="relative">
        {p.children}
      </Box>
    </Box>
  );
}
