import { platformHooks } from "@platform/hooks";

export function useUnreadNotificationsCount(): number {
  return platformHooks.useUnreadNotificationsCount();
}
