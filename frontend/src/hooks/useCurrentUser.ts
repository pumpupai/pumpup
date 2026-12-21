import { platformHooks } from "@platform/hooks";
import type { CurrentUser } from "@/platform/types";

export type { CurrentUser };

export function useCurrentUser(): CurrentUser | null {
  return platformHooks.useCurrentUser();
}
