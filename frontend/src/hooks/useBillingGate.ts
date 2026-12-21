import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import type { BillingBanner } from "@/platform/types";

/// Mirrors the BE run-start gate (`BillingOperations.assertCanStartRun`): a failed charge, or a Free tenant out of
/// credits. `null` = runs can start (or status still loading). Admins get the external billing CTA; members are told
/// to ask one.
export function useBillingGate(rpc: Rpc): BillingBanner | null {
  const status = rpc.billing.status.useQuery({});
  const isAdmin = useIsAdmin();
  if (!status.data) {
    return null;
  }
  const { plan, delinquent, canStartRun, remainingCredits, portalUrl } = status.data;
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
  if (plan === "FREE" && remainingCredits <= 0) {
    return {
      title: "You've used all of your monthly credit.",
      body: isAdmin
        ? "Upgrade to keep your workers running."
        : "Ask an organization admin to upgrade to keep your workers running.",
      cta: isAdmin ? "Choose a plan" : null,
      portalUrl,
    };
  }
  return null;
}
