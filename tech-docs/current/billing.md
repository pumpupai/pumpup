# Billing — Control Plane + Tenant Proxy

Usage billing on credits. A monthly plan buys a block of credits, and agent LLM tokens use them up.

- **Control Plane** (private repo) owns Stripe, Metronome, org provisioning, `changePlan`, Stripe/Metronome webhooks, and the hosted billing portal (`cloud.pumpup.com/billing`).
- **Tenant pod (`backend/cloud`)** holds no Stripe or Metronome SDKs and no local billing fields on `Tenant`; it delegates to the Control Plane over `ControlPlaneApi`.
- **Clerk** stays auth-only (`auth.md`).

## Model

- `Plan` (`FREE` / `PRO` / `MAX`), `Feature`, `Role`, and `PlanProps` live in `backend/common`.
- `BillingOperations` (`backend/core`) is the platform seam (`assertCanStartRun`, `recordTurn`, `getStatus`). Its inner `BillingOperations.BillingStatus` record is also the `billing.status` RPC wire type.
- `NoOpBillingOperations` (`backend/oss`) allows all runs, drops turns, and returns `FREE` with `portalUrl = null`.

## Cloud proxy (`backend/cloud`)

- **`CloudEntitlementsCache`** caches `ControlPlaneApi.getEntitlements()` in Ehcache (`entitlements`, 5-minute TTL). When the Control Plane is unreachable, it logs `WARN` and fails open (`FREE`, `canStartRun = true`).
- **`ControlPlaneBillingService`** implements `BillingOperations`:
  - **`assertCanStartRun`** — reads cached entitlements; throws `402` (`PaymentRequiredException`) and captures `limits:run_start_refused` in PostHog when `canStartRun` is false (delinquent or Free with no credits). Called on every run start (`triggers.md`).
  - **`recordTurn`** — `@Async`. Forwards one `RecordTurnReq` per agent turn (`provider = "google"`, input/cached/output tokens, run/agent/project ids) to `POST /internal/tenant/usage/turns`. Outage errors log `WARN` and the turn stands.
  - **`getStatus`** — projects cached entitlements plus `ControlPlaneProps.billingPortalUrl()` (`<baseUrl>/billing`) into `BillingOperations.BillingStatus`.

## SPA

- `billing.status` is the sole billing RPC procedure (read-only).
- `BillingBanner` (`useBillingGate`) surfaces delinquency or Free out-of-credits warnings with an external link to `portalUrl` (opens in a new tab).
- Settings → Billing opens `portalUrl` in a new tab (both desktop rail and mobile select). There is no in-app billing screen or credits meter.

## Config and local dev

- Pod config: `app.control-plane` (`ControlPlaneProps`: `baseUrl`, `tokenFile`, `clerkOrgId`, `connectTimeout`, `readTimeout`) in cloud `environments.yml` (reads `/var/run/secrets/control-plane/token` per request).
- Vendor config and click-ops (Stripe, Metronome, promo credits) live with the Control Plane.

Skipped edge cases: `known-issues.md`.
