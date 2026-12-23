import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import type { BillingBanner } from "@/platform/types";

/// Mirrors the BE run-start gate (`BillingOperations.assertCanStartRun`): a failed charge, or out of starter credits
/// with no payment card on file. `null` = runs can start (or status still loading). Admins get the external billing
/// CTA; members are told to ask one.
export function useBillingGate(rpc: Rpc): BillingBanner | null {
  const status = rpc.billing.status.useQuery({});
  const isAdmin = useIsAdmin();
  if (!status.data) {
    return null;
  }
  const { delinquent, canStartRun, remainingCredits, portalUrl } = status.data;
  if (canStartRun) {
    return null;
  }
  if (delinquent) {
    return {
      title: "Payment failed.",
      body: isAdmin ? "Update your card to keep runs starting." : "Ask an organization admin to update the card.",
      cta: isAdmin ? "Update card" : null,
      portalUrl,
    };
  }
  if (remainingCredits <= 0) {
    return {
      title: "You're out of starter credits.",
      body: isAdmin
        ? "Add a payment card to keep your workers running."
        : "Ask an organization admin to add a payment card to keep your workers running.",
      cta: isAdmin ? "Add payment card" : null,
      portalUrl,
    };
  }
  return null;
}
