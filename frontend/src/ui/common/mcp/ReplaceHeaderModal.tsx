import { Button, Group, Modal, Stack } from "@mantine/core";
import { HeaderFields } from "./ConnectPickerModal";
import type { Reconnect } from "./useReconnect";

/// Reconnect a header connection: a new header name and value, tested before it is saved.
export function ReplaceHeaderModal(p: { replace: Reconnect["replace"] }) {
  const { replace } = p;
  return (
    <Modal onClose={replace.close} opened={replace.opened} title={replace.title}>
      <form noValidate onSubmit={replace.save}>
        <Stack gap="md">
          <HeaderFields form={replace.form} />
          <Group justify="flex-end">
            <Button loading={replace.saving} type="submit">
              Save
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
