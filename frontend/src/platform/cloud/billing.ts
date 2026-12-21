import type { Rpc } from "@/graphs/ApplicationGraph";
import { useBillingGate as useCloudBillingGate } from "@/hooks/useBillingGate";
import type { BillingBanner } from "@/platform/types";

export function useBillingGate(rpc: Rpc): BillingBanner | null {
  return useCloudBillingGate(rpc);
}
