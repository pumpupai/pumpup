import { Alert, Button, Center, Paper, PasswordInput, Stack, TextInput, Title } from "@mantine/core";
import { isNotEmpty, useForm } from "@mantine/form";
import { useState } from "react";

type Props = {
  onSuccess: (token: string) => void;
};

type LoginValues = {
  email: string;
  password: string;
};

/// Standalone password login screen mounted before React app boot on OSS.
export function OssLoginScreen(p: Props) {
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const form = useForm<LoginValues>({
    initialValues: { email: "", password: "" },
    validate: {
      email: isNotEmpty("Email is required"),
      password: isNotEmpty("Password is required"),
    },
  });

  async function handleSubmit(values: LoginValues) {
    setError(null);
    setSubmitting(true);
    try {
      const resp = await fetch("/public/auth/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email: values.email.trim(), password: values.password }),
      });
      if (resp.ok) {
        const body = (await resp.json()) as { token: string };
        p.onSuccess(body.token);
        return;
      }
      if (resp.status === 401) {
        setError("Invalid email or password");
      } else {
        setError("Sign-in failed. Try again.");
      }
    } catch {
      setError("Cannot reach server. Try again.");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Center mih="100vh" p="md">
      <Paper maw={380} p="xl" radius="md" shadow="sm" w="100%" withBorder>
        <Stack gap="md">
          <Title order={3}>Pump Up</Title>
          <form noValidate onSubmit={form.onSubmit(handleSubmit)}>
            <Stack gap="sm">
              {error && (
                <Alert color="red" variant="light">
                  {error}
                </Alert>
              )}
              <TextInput
                autoComplete="username"
                autoFocus
                label="Email"
                placeholder="you@example.com"
                withAsterisk
                {...form.getInputProps("email")}
              />
              <PasswordInput
                autoComplete="current-password"
                label="Password"
                withAsterisk
                {...form.getInputProps("password")}
              />
              <Button fullWidth loading={submitting} mt="xs" type="submit">
                Sign in
              </Button>
            </Stack>
          </form>
        </Stack>
      </Paper>
    </Center>
  );
}
