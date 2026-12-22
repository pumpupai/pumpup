---
title: "Webhook authentication and payloads"
description: "Start a run with an HTTP POST request. Authenticate the sender and reuse the event ID on retries."
---

[Connect a webhook](../connections/webhooks.md) to start a run from another service. Pump Up returns the run ID as soon as it accepts the request. The agent works on the job separately.

The webhook starts runs only. Pump Up has no general public REST API or SDK.

## Before you begin

[Test the agent manually](../runs/start.md#start-a-run-manually). Only project owners can turn a webhook on or off or change its authentication settings. Project members can view the settings.

## Turn on a webhook

Each agent has one webhook. It is off by default.

1. Open **Triggers** in the project sidebar.
2. Under **Webhooks**, select **Add webhook** and choose the agent. You can also use the **On** switch under **Settings** > **Triggers** > **Webhook** on the agent's page.
3. Copy the webhook URL. It has the following format.

```text
https://<server>/api/webhooks/trigger/<agentId>/<token>
```

Keep the URL private. Turning off the webhook invalidates its URL immediately. If you turn it back on, update the sender with the new URL.

## Configure authentication

On the webhook card, choose an **Authentication** mode, enter its settings, and select **Save**.

| Mode | When to use it | Required headers |
| --- | --- | --- |
| **API key** (default) | Your code can send a Pump Up Cloud organization key. | `Authorization: Bearer <organization API key>` |
| **HMAC** | The sender signs the request body with a shared secret. | The signature header you configure |
| **Standard Webhooks** | The sender uses [Standard Webhooks](https://www.standardwebhooks.com/) or Svix. | `webhook-id`, `webhook-timestamp`, and `webhook-signature`, or their `svix-` equivalents |
| **No key** | The sender cannot supply a key or signature. Anyone with the URL can start a run. | No authentication headers |

For **HMAC** and **Standard Webhooks**, Pump Up encrypts the signing secret and hides it after you save it. Enter the secret again each time you save the settings.

### API key

On Pump Up Cloud, get a key for the agent's organization in **Workspace settings** > **API keys**. Ask an organization admin if you need access. The self-hosted edition does not support organization API keys. Use a signed webhook there if the sender supports one.

### HMAC

Pump Up checks the HMAC-SHA256 signature of the raw request body. Match these settings to the sender's configuration.

| Field | What to enter | GitHub example |
| --- | --- | --- |
| **Signature header** | Name of the header that carries the signature | `X-Hub-Signature-256` |
| **Encoding** | `Hex` or `Base64` | `Hex` |
| **Prefix** | Text before the digest, if any | `sha256=` |
| **Signing secret** | The same secret you set on the sender | Your GitHub webhook secret |

### Standard Webhooks

Enter the signing secret that starts with `whsec_`. Pump Up rejects timestamps outside a 5-minute window.

## Send a webhook request

Send a JSON object in the body of an HTTP `POST` request. Set `Content-Type` to `application/json`. The webhook does not accept arrays, individual values, form data, or file uploads.

This example uses **API key** mode. Set `PUMPUP_WEBHOOK_URL` to the URL you copied and `PUMPUP_API_KEY` to your organization key.

```bash
curl --request POST "$PUMPUP_WEBHOOK_URL" \
  --header "Authorization: Bearer $PUMPUP_API_KEY" \
  --header "Content-Type: application/json" \
  --header "Idempotency-Key: signup-4821" \
  --data '{"event": "user_signed_up", "person": {"email": "ana@example.com", "plan": "trial"}}'
```

Pump Up responds with `201 Created` and a run ID. For example, the response body might look like this.

```json
{"id": "0123456789abcdef01234567"}
```

Pump Up uses the agent's name and the UTC receipt time to name the run. The JSON object becomes the run's **Input data**. In the agent's instructions, specify which fields to read. In this example, the email address is in `person.email`.

## Avoid duplicate runs

Assign a unique ID to each event. **Reuse that ID when you retry the same event.** For example, retry the request above with `signup-4821`. Use a different ID for the next signup.

| Mode | Event ID header |
| --- | --- |
| **API key** | `Idempotency-Key` (optional) |
| **No key** or **HMAC** | The optional **Event id header** you set on the webhook card, such as `X-GitHub-Delivery` |
| **Standard Webhooks** | `webhook-id` or `svix-id` (required) |

For the same agent and event ID, Pump Up returns `201 Created` with the original run ID. It keeps the original input. Without an event ID, each delivery starts a run.

If two copies arrive at the same time, one may return `409 Conflict`. Retry with the same event ID to get the original run ID.

## Rate limits and error codes

Each agent's webhook accepts up to **120 requests per hour**.

| HTTP status | What to do |
| --- | --- |
| `400` | Send a valid JSON object. |
| `401` | Check the API key or signature. For signed requests, check the header names, secret, and timestamp if applicable. |
| `402` | Ask an admin to check for a failed payment or a Free plan with no credits left. |
| `404` | Check that the webhook is on. Copy its current URL from **Triggers**. |
| `409` | Another request used the same event ID at the same time. Retry with that ID. |
| `429` | Reduce the request rate and retry later. |
| `5xx` | Wait briefly and retry with the same event ID. |

## See also

- [Start a run](../runs/start.md)
- [Billing and credits](../workspace/billing.md)
- [Troubleshooting](../help/troubleshooting.md)
