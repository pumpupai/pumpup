import {
  ActionIcon,
  Box,
  Button,
  Checkbox,
  FileButton,
  Group,
  Input,
  MultiSelect,
  NumberInput,
  Radio,
  Select,
  Slider,
  Stack,
  Switch,
  Text,
  Textarea,
  TextInput,
} from "@mantine/core";
import { DateInput, DateTimePicker, TimePicker } from "@mantine/dates";
import dayjs from "dayjs";
import { Paperclip, Upload, WandSparkles, X } from "lucide-react";
import { type ReactNode, useRef } from "react";
import { ACCEPT } from "@/hooks/uploads";
import type { Attachment, Field } from "@/rpc/types";
import { AgentSuggestion } from "./AgentSuggestion";
import classes from "./FieldInput.module.css";
import { type FieldForm, INLINE_OPTIONS_MAX } from "./fieldForm";

/// `<input type>` hint and placeholder per declared text format.
const INPUT_TYPE = { EMAIL: "email", PHONE: "tel", URL: "url" } as const;
const TEXT_PLACEHOLDER = { EMAIL: "name@example.com", PHONE: "+1 555 0100", URL: "https://" } as const;

/// One field of a request's answer or a project form — the Mantine control for its Field arm, wired to the VM's form via
/// `getInputProps` (value/onChange/error); values stay in the BE's wire shape (strings / numbers /
/// string[] / booleans / ISO temporal strings). The `??` fallbacks cover the one render before the
/// form seeds (inputs must stay controlled). The agent's suggestion, when it made one, sits under the control.
export function FieldInput(p: { field: Field; vm: FieldForm }) {
  const { field, vm } = p;
  const ip = vm.form.getInputProps(field.id);
  const suggestion = vm.suggestions[field.id];
  const callout = suggestion && (
    <AgentSuggestion attached={suggestion.attached}>
      <WandSparkles size={14} />
      <Text size="xs">
        {suggestion.lead}
        {suggestion.value && (
          <>
            {" "}
            <b>{suggestion.value}</b>
          </>
        )}
        {suggestion.detail}
      </Text>
    </AgentSuggestion>
  );
  // squares an input box's bottom corners, where the suggestion joins it
  const box = suggestion?.attached ? { input: classes.attachedInput } : undefined;
  // FileButton's native input keeps its last value, so re-picking the same file (after a remove) would
  // fire no onChange — reset it after every pick.
  const resetFile = useRef<() => void>(null);
  // withAsterisk, NOT required: validation is Mantine-only (the <form> is noValidate) — the native
  // attribute would otherwise trigger browser constraint validation, swallowing the form submit.
  const common = {
    label: field.label,
    description: field.description,
    descriptionProps: { fz: "sm", mb: "xs" },
    withAsterisk: field.required,
    // the suggestion goes inside the wrapper, so a validation error renders below it
    inputContainer: (input: ReactNode) => (
      <>
        {input}
        {callout}
      </>
    ),
  };
  switch (field.type) {
    case "Text":
      return (
        <TextInput
          {...common}
          {...ip}
          classNames={box}
          maxLength={field.maxLength ?? undefined}
          placeholder={field.format ? TEXT_PLACEHOLDER[field.format] : undefined}
          type={field.format ? INPUT_TYPE[field.format] : undefined}
          value={ip.value ?? ""}
        />
      );
    case "TextArea":
      return (
        <Textarea
          {...common}
          {...ip}
          autosize
          classNames={box}
          maxLength={field.maxLength ?? undefined}
          minRows={2}
          value={ip.value ?? ""}
        />
      );
    case "Number":
      return (
        <NumberInput
          {...common}
          {...ip}
          allowDecimal={!field.integerOnly}
          classNames={box}
          max={field.max ?? undefined}
          min={field.min ?? undefined}
          value={ip.value ?? ""}
        />
      );
    case "Slider":
      return (
        <Input.Wrapper {...common} error={ip.error} labelElement="div">
          <Slider
            marks={[
              { value: field.min, label: String(field.min) },
              { value: field.max, label: String(field.max) },
            ]}
            max={field.max}
            mb="md"
            min={field.min}
            mt="xl"
            onChange={ip.onChange}
            step={field.step ?? undefined}
            thumbLabel={field.label}
            value={ip.value ?? field.min}
          />
        </Input.Wrapper>
      );
    case "Select":
      if (field.options.length <= INLINE_OPTIONS_MAX) {
        return (
          <Radio.Group {...common} {...ip} value={ip.value ?? ""}>
            <Stack gap="xs" mt={6}>
              {field.options.map((o) => (
                <Radio.Card className={classes.optionCard} key={o} p="sm" radius="md" value={o}>
                  <Group gap="sm" wrap="nowrap">
                    <Radio.Indicator />
                    <Text size="sm">{o}</Text>
                  </Group>
                </Radio.Card>
              ))}
            </Stack>
          </Radio.Group>
        );
      }
      return (
        <Select
          {...common}
          {...ip}
          classNames={box}
          clearable
          data={field.options}
          nothingFoundMessage="No matching options"
          placeholder="Pick one"
          searchable
          value={ip.value || null}
        />
      );
    case "Multiselect":
      if (field.options.length <= INLINE_OPTIONS_MAX) {
        return (
          <Checkbox.Group {...common} {...ip} value={ip.value ?? []}>
            <Stack gap="xs" mt={6}>
              {field.options.map((o) => (
                <Checkbox.Card className={classes.optionCard} key={o} p="sm" radius="md" value={o}>
                  <Group gap="sm" wrap="nowrap">
                    <Checkbox.Indicator />
                    <Text size="sm">{o}</Text>
                  </Group>
                </Checkbox.Card>
              ))}
            </Stack>
          </Checkbox.Group>
        );
      }
      return (
        <MultiSelect
          {...common}
          {...ip}
          classNames={box}
          clearable
          data={field.options}
          nothingFoundMessage="No matching options"
          placeholder="Pick any that apply"
          searchable
          value={ip.value ?? []}
        />
      );
    case "DateField":
      return (
        <DateInput
          {...common}
          {...ip}
          classNames={box}
          clearable
          maxDate={field.max?.toString()}
          minDate={field.min?.toString()}
          placeholder="Pick a date"
          value={ip.value || null}
        />
      );
    case "Time":
      return (
        <TimePicker
          {...common}
          {...ip}
          classNames={box}
          clearable
          max={field.max?.toString()}
          min={field.min?.toString()}
          value={ip.value ?? ""}
          withDropdown
        />
      );
    case "DateTime":
      // BE wants `LocalDateTime.parse` ISO ("…T…"); the picker speaks "YYYY-MM-DD HH:mm:ss".
      // dayjs parses both, so it does the translation in each direction.
      return (
        <DateTimePicker
          {...common}
          {...ip}
          classNames={box}
          clearable
          maxDate={field.max?.toPlainDate().toString()}
          minDate={field.min?.toPlainDate().toString()}
          onChange={(v) => vm.form.setFieldValue(field.id, v ? dayjs(v).format("YYYY-MM-DDTHH:mm:ss") : "")}
          placeholder="Pick date & time"
          value={ip.value ? dayjs(ip.value).format("YYYY-MM-DD HH:mm:ss") : null}
        />
      );
    case "Switch":
      // No `withAsterisk` — Switch isn't an Input.Wrapper, so the prop would leak onto the DOM input
      // (and it's exempt from required anyway). For the same reason it has no inputContainer for the suggestion.
      return (
        <Box>
          <Switch
            description={common.description}
            label={common.label}
            {...vm.form.getInputProps(field.id, { type: "checkbox" })}
          />
          {callout}
        </Box>
      );
    case "FileField": {
      // The value is the wire answer itself — `[{uploadId, label}]`, each landed by the VM's upload.
      const files: Attachment[] = ip.value ?? [];
      return (
        <Input.Wrapper {...common} error={ip.error} labelElement="div">
          <Stack align="flex-start" gap="xs" mt={6}>
            {files.map((f, i) => (
              <Group gap="xs" key={f.uploadId} wrap="nowrap">
                <Paperclip size={14} />
                <Text size="sm">{f.label}</Text>
                <ActionIcon
                  aria-label={`Remove ${f.label}`}
                  onClick={() => vm.removeFile(field.id, i)}
                  size="sm"
                  variant="subtle"
                >
                  <X size={14} />
                </ActionIcon>
              </Group>
            ))}
            <FileButton
              accept={ACCEPT}
              multiple={field.multiple}
              onChange={(picked) => {
                vm.pickFiles(field, picked);
                resetFile.current?.();
              }}
              resetRef={resetFile}
            >
              {(props) => (
                <Button
                  {...props}
                  leftSection={<Upload size={14} />}
                  loading={vm.uploading}
                  size="xs"
                  variant="default"
                >
                  {field.multiple ? "Add files" : "Choose file"}
                </Button>
              )}
            </FileButton>
          </Stack>
        </Input.Wrapper>
      );
    }
  }
}
