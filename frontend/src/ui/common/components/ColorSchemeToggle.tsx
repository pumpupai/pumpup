import { Button, Group, useMantineColorScheme } from "@mantine/core";

export function ColorSchemeToggle() {
  const { setColorScheme } = useMantineColorScheme();

  return (
    <Group justify="center" mt="xl">
      <Button onClick={() => setColorScheme("light")} size="xs" variant="default">
        Light
      </Button>
      <Button onClick={() => setColorScheme("dark")} size="xs" variant="default">
        Dark
      </Button>
      <Button onClick={() => setColorScheme("auto")} size="xs" variant="default">
        Auto
      </Button>
    </Group>
  );
}
