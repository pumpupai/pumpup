---
title: "Webhooks for any sender"
categories: ["Improved"]
date: 2026-11-16
featurebase_id: "6afb97cfd93619a43b6d75e4"
---

Agent webhooks now take calls from services that can't send an API key. The app owner picks how each call is checked: an organization API key, a signature (HMAC or Standard Webhooks), or no key. The webhook takes any JSON object, and the whole body becomes the run's input data.

What changed for existing webhooks:

- Each webhook is off until the owner turns it on in the agent's **Settings** tab under **Triggers**, and it has a new URL. The old URL stopped working.
- The `name`, `data` and `text` fields are gone. Send the event as it is.
- The webhook no longer accepts files.

See [Start runs from a webhook](../reference/webhooks.md).
