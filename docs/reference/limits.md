---
title: "Platform limits"
description: "Check sizes, timeouts, and limits for files, tables, agent runs, and triggers."
---

| Area | Limit |
| --- | --- |
| [File uploads](../build/context.md#supported-file-types) | 50 MB per context file, run input file, or form upload |
| [Assistant attachments](../build/projects.md#share-files-with-assistant) | 10 files per message |
| Tables | 8 KB per row, 100 rows per agent read, 10,000 per Python read, 1,000 per Python batch write, 5 seconds per query |
| Scratch pad | 4 KB per project |
| Reports | 50,000 rows per dataset in the browser |
| Parallel runs | 3 levels below the top-level run |
| Agent turns | 20 consecutive turns. A human response or the return of child run results resets the count. |
| Tool calls | 100 per turn, up to 50 for any one tool |
| Agent waits | 5 minutes per wait during a turn |
| Schedule checks | Every 5 minutes. Several missed times result in one run. |
| Inbound webhooks | 120 requests per hour per agent |
| Run workspace on disk | Eligible for cleanup 3 days after a run finishes. Pump Up rebuilds the workspace from stored files if the run resumes. |

See the [agent harness reference](./architecture.md) for how Pump Up handles parallel runs, stores data, and runs scripts.
