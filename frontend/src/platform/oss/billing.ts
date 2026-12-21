import type { Rpc } from "@/graphs/ApplicationGraph";
import type { BillingBanner } from "@/platform/types";

/// OSS never blocks runs on cloud billing.
export function useBillingGate(_rpc: Rpc): BillingBanner | null {
  return null;
}
