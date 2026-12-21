import { platformHooks } from "@platform/hooks";

export function useIsAdmin(): boolean {
  return platformHooks.useIsAdmin();
}
