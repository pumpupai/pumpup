# Webhooks — Outbox & Relay

Outbound only. The **inbound** trigger endpoint (`POST /api/webhooks/trigger/{agentId}/{token}`) is a run trigger, not a webhook subsystem — `triggers.md`. Clerk's inbound sync webhook is in `auth.md`; the Stripe and Metronome billing webhooks in `billing.md`.

## Model

- The authoritative event log — the regular, append-only `event` collection — **is the outbox**. No separate outbox collection, no change streams, no second datastore.
- Delivery is a relay over that log: poll new events, hand each to Svix, advance a cursor. **Svix owns retry, backoff, fan-out, signing, and dead-letter** — we reimplement none of it.

## The relay — `pumpup.io.webhook.WebhookRelay`

- Polled by `Tasks.pollWebhookRelay`, a fixed-delay `@Scheduled` job: the next poll waits for the last, on the scheduler's own fixed-delay virtual thread. Single node, single thread, graceful shutdown.
- **One global cross-tenant cursor** (not per-org). The thread runs with no `SecurityContext`, so the tenant query aspect adds no filter and the scan spans all tenants.
- Each poll: query events past the watermark → `WebhookSender.send(projectId, event)` per event → advance the watermark.
- **Routing** is per-event to the tenant's Svix app, keyed by the tenant id (`Event.doc().tenant()`) — one identifier, no Clerk-ext-id lookup. Svix-app/endpoint *provisioning* lives in Svix, not here.
- **Mocked for now:** `WebhookSender.Logging` logs the would-be POST. Real Svix is one more `WebhookSender` impl — the relay doesn't change.

## Cursor / watermark

- Watermark = the last delivered event's `ObjectId`, persisted on local disk via `KvStore`/MVStore (not Mongo). The cursor rides the `_id` PK — no timestamp field, no extra index.
- Each poll's lower bound = take the watermark's second, **subtract N** (`rewind`), and **floor** to the minimum ObjectId of that second (timestamp bytes set, lower 8 zeroed). Query `_id > bound`.
  - Rewind covers an event with a lower `_id` becoming *visible late* under concurrent writes; flooring covers the same-second gap. Both are required.
  - `rewind` (N) is sized to worst-case Atlas write-to-visible latency — **independent of poll rate**.
  - Correctness leans on **dedup absorbing the re-scanned overlap**: Svix dedups on the event id (used as the message / idempotency key).
- **Start-from-now:** an empty watermark (fresh disk / first boot) is seeded to the current second, so pre-existing history isn't replayed.
- **Drain:** a poll pages forward (`_id > cursor`) until a partial page, advancing after each — a backlog larger than one batch clears within the poll, not over many.

## Idempotency

Delivery dedup is Svix's, keyed on the event id ([#96](https://github.com/pumpupai/monorepo/issues/96) retired ingest-side idempotency); events are recorded once, so the outbox never double-delivers downstream.

## Config — `app.webhook-relay`

`enabled` (off in tests — they drive `pollOnce()` directly) · `poll-interval` (PT30S) · `rewind` (PT5S) · `batch-size` (100, the page size).

## Deferred (not built)

Change streams / resume tokens / checkpoint collection · separate outbox collection · DLQ / leader election / failover lease · monotonic sequence (exact zero-redelivery cursor) · per-org cursors · batched send to Svix · Svix app/endpoint provisioning · archival (Atlas Online Archive, partial open-run indexes — the first scaling lever if cold-storage cost ever bites).
