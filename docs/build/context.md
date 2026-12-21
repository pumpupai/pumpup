---
title: "Add files and context"
description: "Give agents reference material, like a style guide or policy."
featurebase_id: "8873853"
---

Agents do better work when they can read what a person would use for the job, such as your email preferences, example replies, or refund policy.

| Add it to | Used by |
| --- | --- |
| The project | Every agent in the project |
| An agent | That agent only |
| A run's input | That run only |

## Upload a file

1. Open the project's **Settings**, or an agent's **Settings** tab.
2. Under **Data**, select **Upload file**.
3. Tell **Assistant** how to use it, for example: `Use example-replies.md as a model for tone.`

Uploading a file with the same name replaces the old one. The project owner can manage files.

## Supported files

PDF, text (Markdown, CSV, JSON, YAML, XML), Word (`.docx`), Excel (`.xlsx`), JPEG, PNG, GIF, and WebP, up to 50 MB each.

## Passwords and API keys

Don't put credentials in files, instructions, or Assistant. Use [Secrets](../connections/secrets.md) instead.
