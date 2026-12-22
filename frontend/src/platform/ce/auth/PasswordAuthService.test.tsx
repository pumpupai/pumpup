import { render, screen, userEvent, waitFor } from "@test-utils";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { PublicConfig } from "@/platform/types";
import { CeLoginScreen } from "./CeLoginScreen";
import { PasswordAuthService } from "./PasswordAuthService";

const CE_CONFIG: PublicConfig = {
  target: "ce",
  features: { billing: false, notifications: false, push: false },
};

afterEach(() => {
  window.localStorage.clear();
  vi.restoreAllMocks();
});

describe("CeLoginScreen", () => {
  it("shows validation errors when submitted empty", async () => {
    const onSuccess = vi.fn();
    render(<CeLoginScreen onSuccess={onSuccess} />);

    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    expect(screen.getByText("Email is required")).toBeTruthy();
    expect(screen.getByText("Password is required")).toBeTruthy();
    expect(onSuccess).not.toHaveBeenCalled();
  });

  it("shows an error alert on 401 and calls onSuccess on 200", async () => {
    const onSuccess = vi.fn();
    const fetchMock = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ token: "jwt-123" }), { status: 200 }));

    render(<CeLoginScreen onSuccess={onSuccess} />);

    await userEvent.type(screen.getByLabelText(/Email/), "admin@pumpup.local");
    await userEvent.type(screen.getByLabelText(/Password/), "wrong");
    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    expect(await screen.findByText("Invalid email or password")).toBeTruthy();
    expect(onSuccess).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    await waitFor(() => expect(onSuccess).toHaveBeenCalledWith("jwt-123"));
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});

describe("PasswordAuthService", () => {
  it("rehydrates a stored JWT from localStorage", async () => {
    window.localStorage.setItem("pumpup_ce_token", "stored-jwt");

    const auth = new PasswordAuthService();
    await auth.init(CE_CONFIG);

    expect(await auth.getAccessToken()).toBe("stored-jwt");
  });

  it("mounts the login screen when no JWT is stored and saves the new token", async () => {
    const rootEl = document.createElement("div");
    rootEl.id = "root";
    document.body.appendChild(rootEl);

    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      new Response(JSON.stringify({ token: "fresh-jwt" }), { status: 200 }),
    );

    const auth = new PasswordAuthService();
    const initPromise = auth.init(CE_CONFIG);

    await userEvent.type(await screen.findByLabelText(/Email/), "admin@pumpup.local");
    await userEvent.type(screen.getByLabelText(/Password/), "password");
    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    await initPromise;
    expect(await auth.getAccessToken()).toBe("fresh-jwt");
    expect(window.localStorage.getItem("pumpup_ce_token")).toBe("fresh-jwt");

    rootEl.remove();
  });
});
