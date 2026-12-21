import { useLocalStorage } from "@mantine/hooks";

/// The order this browser keeps the rail's projects in, as project ids; projects it has not placed yet follow, in the list's order.
export function useProjectOrder() {
  return useLocalStorage<string[]>({ key: "pu.projectOrder", defaultValue: [], getInitialValueInEffect: false });
}
