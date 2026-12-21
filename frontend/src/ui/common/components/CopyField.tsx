import { ActionIcon, CopyButton, Group, TextInput, Tooltip } from "@mantine/core";
import { Check, Copy, ExternalLink } from "lucide-react";

/// The right section's width: one `sm` icon button with the input's edge padding, or two side by side.
const ONE_BUTTON_WIDTH = 36;
const TWO_BUTTONS_WIDTH = 64;

/// A URL to hand out, read-only, with buttons to copy it and, given `open`, to open it in a new tab.
export function CopyField(p: { label: string; value: string; open?: boolean }) {
  return (
    <TextInput
      aria-label={p.label}
      readOnly
      rightSection={
        <Group gap={2} wrap="nowrap">
          {p.open && (
            <Tooltip label="Open" withArrow>
              <ActionIcon
                aria-label={`Open ${p.label}`}
                color="gray"
                component="a"
                href={p.value}
                rel="noopener"
                size="sm"
                target="_blank"
                variant="subtle"
              >
                <ExternalLink size={14} />
              </ActionIcon>
            </Tooltip>
          )}
          <CopyButton timeout={2000} value={p.value}>
            {({ copied, copy }) => (
              <Tooltip label={copied ? "Copied" : "Copy"} withArrow>
                <ActionIcon
                  aria-label={`Copy ${p.label}`}
                  color={copied ? "teal" : "gray"}
                  onClick={copy}
                  size="sm"
                  variant="subtle"
                >
                  {copied ? <Check size={14} /> : <Copy size={14} />}
                </ActionIcon>
              </Tooltip>
            )}
          </CopyButton>
        </Group>
      }
      rightSectionWidth={p.open ? TWO_BUTTONS_WIDTH : ONE_BUTTON_WIDTH}
      value={p.value}
    />
  );
}
