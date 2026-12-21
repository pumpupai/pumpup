# Authentication and tenancy

Spring Security with Clerk as the external auth provider. `AuthConfig` has one filter chain per kind of caller. Each chain pairs a token decoder with a handler (`infra.auth.clerk`) that builds the principal. Chains run in `@Order`, as listed; the first match wins:

| Chain | Paths | Token | Handler |
| --- | --- | --- | --- |
| Org API key | `/api/**` | Clerk opaque API key | `ApiKeyHandler` |
| Public pages | `/public/**` | none (permit-all) | — |
| SPA | `/rpc`, `/rest`, `/web` | Clerk session JWT (`typ: JWT`) | `SpaUserHandler` |
| MCP client consent | `/authorize/oauth2/code/**` | none (permit-all) | — |
| SPA shell | everything else (the SPA and its static files) | none (permit-all) | — |

The public pages chain serves public form links (`triggers.md`): stateless, no CSRF (no cookies), a public `Cache-Control` of 2 minutes so Cloud CDN caches the page, and its own CSP that allows only our stylesheet, the blades.css CDN, Google Fonts and Turnstile. Any site may embed the pages in an iframe (no `frame-ancestors`, no `X-Frame-Options`).

The SPA shell chain is last and exists for the security headers: HSTS, `nosniff`, `X-Frame-Options: DENY` and a CSP of `frame-ancestors 'none'; object-src 'none'; base-uri 'self'`. Actuator serves only `health` over HTTP, without details; `info` and the health details are on JMX only.

## SPA — Clerk session JWTs

- **Clerk owns authentication and org membership, and nothing else.** The JWT gives who (`sub`), which org (`o.id`), the role and permission matrix, and the inputs for a first sign-in (email, name, org name). We write nothing of ours to Clerk metadata and the token carries none of our ids, so one Clerk instance can serve several databases (dev slots, staging).
- **Identity comes from our database, cached.** `AuthService.findCreateAuthUser` returns an `AuthUser` (ids, timezone, locale) from a Caffeine cache keyed by Clerk user id (30 minutes). A miss finds or creates the user and singleton `Tenant` (held in `TenantStore`, volatile-cached in memory and refreshed in place on `save()`). The entry is evicted on user delete and settings change.
- A bad or stale token (missing claim, `azp` not an app domain, inactive session) is a 401, not a 500. On `k8s`, `SpaUserHandler` also rejects tokens whose `o.id` does not match `app.control-plane.clerk-org-id` (`known-issues.md`). Stateless JWT validation uses `ClerkJwtSupport` (`backend/common`) against Clerk's JWKS (`spring.security.oauth2.resourceserver.jwt`).

## OSS — `users.yaml` password auth

- **Users file**: `OssUsersProps` binds top-level `users:` from `users.yaml` (loaded via `SPRING_CONFIG_ADDITIONAL_LOCATION`), validated at boot for non-empty users, unique case-insensitive emails, and at least one `ADMIN`. `OssUsersStore` indexes users by email and supplies `FileOrgDirectory`.
- **Self-issued HS256 JWTs**: `POST /public/auth/login` (`PasswordAuthController`, `Cache-Control: no-store`) checks bcrypt hashes and returns a JWT signed by `OssJwtService` using a persisted 256-bit HMAC key at `<app.core.data-path>/jwt.key`.
- **Shared SPA chain**: `PasswordAuthConfigurer` supplies `SpaAuthConfigurer` (`OssJwtService.jwtDecoder()` + `PasswordUserHandler`) to `AuthConfig`, building the same `SpaUserPrincipal` (`infra.auth`). The OSS SPA (`PasswordAuthService` + `OssLoginScreen`) stores the JWT in `localStorage` and reloads to login on `401`.

## Roles and permissions

- `ClerkJwtAuthoritiesConverter` maps Clerk claims to authorities (`ROLE_*`, `org:<feature>:<verb>`). Enums (`Role`, `Plan`, `Feature`) live in `backend/common`. Billing and plan enforcement go through `BillingOperations` (`billing.md`), not principal authorities.
- Org roles are `ADMIN` and `MEMBER` (Clerk `org:admin`, `org:member`); ADMIN includes MEMBER (`AuthConfig.roleHierarchy`). The role is parsed once and kept on the principal (`PUPrincipal.isAdmin()`).
- A method with no gate is open to any signed-in org user. `@RequiresRole(Role.ADMIN)`, a `@PreAuthorize` meta-annotation, gates connections, secrets, skills, and project takeover. It works on RPC procedures, because they are called through the Spring proxy. A denial is a 403.
- Clerk's org permissions are a bitmask: `o.fpm[i]` is a mask over the verbs in `o.per` for feature `fea[i]`, lowest bit first.

## Project membership

- A project has `owners` and `members` (user ids). The creator is the first owner; owners are always members, and there is at least one. Any owner promotes or demotes another (`projects.updateOwners`). Any org user can create a project.
- A member sees the project, its agents, runs and requests; starts, cancels and resumes runs; and answers requests. The owner also edits the project and its agents, deletes projects, agents and runs, sets the members and the owners and binds connections.
- **An org admin has no project rights.** The one exception is the takeover: `projects.listAll` and `projects.takeOver` (`@RequiresRole(ADMIN)`, Settings → Projects) list every project with its owners and add the admin to them. The other owners stay.
- `ProjectAccess` (`infra.auth`) holds the checks: `requireMember` and `requireOwner`, by project id or by the id of an agent, run or event. Each RPC procedure calls one on its first line, as does the file download `GET /rest/uploads/{id}` (`upload.md`); they are not annotations. A refusal is a 403.
- Lists leave out the projects the caller is not a member of (`ProjectService.findProjects`, `HitlSearchService`).
- The run loop, the scheduler and the webhook trigger call the services directly and are not checked. The webhook's on/off and mode are owner-only (`agents.setWebhookEnabled`, `agents.setWebhookAuth`).

## Org API keys (`/api/**`)

Clerk org API keys are opaque; `ApiKeyHandler` delegates verification to the Control Plane (`POST /internal/tenant/auth/verify-api-key`) and builds `ApiKeyPrincipal` (`ROLE_AGENT`, no end user) against the pod's configured `app.control-plane.clerk-org-id`. The chain serves nothing now; it stays for the next API. The agent webhook has its own permit-all chain on `/api/webhooks/trigger/**`, ordered first, and checks the key itself in `ApiKey` mode through `ApiKeyHandler.findPrincipal` (`triggers.md`).

## MCP client consent callback

`mcpClientOAuthFilterChain` handles a provider's redirect back to us after a consent we started; the `state` of that consent is the guard. It also serves our CIMD document. There is no principal on this path. Flow: `mcp-client.md`.

## Clerk webhooks (inbound)

Clerk webhooks (`organization.updated`, `organization.deleted`) are handled by the Control Plane, not the tenant pod.

## Single-tenant model

Each pod serves one organization with its own Atlas database and GCS bucket. Domain documents carry no `tenant` foreign key and queries run unscoped. `TenantStore` holds the singleton `Tenant` document (cached in memory via a `volatile` field, refreshed on `save()`). Scheduled tasks and background loops run under `AuthUtils.getOrgSystemToken(tenant)`.
