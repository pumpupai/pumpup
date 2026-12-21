# Pump Up public documentation

This folder is the source for the help center at <https://help.pumpup.com>, hosted by Featurebase. Each folder is one help center collection (`featurebase.yml` maps folder to collection). Each page is plain GitHub-flavored markdown with `title` and `description` frontmatter. Link to other pages with relative `.md` links. Page order within a collection is set in the Featurebase dashboard.

## Publishing

- New page or changelog entry: `mise run //docs:new <file>` creates it in Featurebase as a draft and writes its `featurebase_id` into the frontmatter. A file without one fails the sync.
- Push to `deploy/k8s-prod`: CD (`.github/workflows/public-docs.yml`) runs `sync.py sync`, which publishes every page and deletes live articles that no longer have a file. `mise run //docs:sync --dry-run` shows the payloads locally.
- Changelog entries live in `changelog/` (frontmatter `title`, `categories` from New, Improved and Fixed, `date`). Write one only for a big change, such as a new feature or a major improvement; never for a small fix or tweak. The sync only ever saves them as drafts; Mandeep publishes each in Featurebase and chooses there whether to email subscribers.
- To remove a changelog entry, delete it in Featurebase and delete its file in the same deploy. The sync never deletes changelog entries, and a file whose entry is gone fails the sync with a 404.

Do not change product settings or start production runs just to collect screenshots. Use fictional cases for examples. Keep prices and allowances in the app rather than duplicating them here.

## Writing style

Use Stripe's Dashboard guides as the sentence-level model and Notion's help articles for interface instructions:

- [Stripe: Use the Dashboard](https://docs.stripe.com/invoicing/dashboard)
- [Stripe: Manage invoices](https://docs.stripe.com/invoicing/dashboard/manage-invoices)
- [Notion: Create a page](https://www.notion.com/help/create-your-first-page)
- [Notion: Add and manage connections](https://www.notion.com/help/add-and-manage-connections-with-the-api)

Apply these conventions to every public page:

- Begin with the capability and its purpose. Use a short example to explain when it is useful.
- Use an action verb in task headings. Write numbered steps for a sequence.
- Name the control and action: “Select **Create run**.” Describe what happens next.
- Use direct subjects and verbs. Keep one main idea per sentence and one subject per paragraph.
- State permissions and prerequisites before the steps that require them.
- Use tables to compare options, statuses, or fields. Keep protocol details in Reference.
- Cut repeated explanations, coaching about how to phrase a request, hypothetical scenes, slogans, and reassurance.
- Describe current behavior. Label illustrative output and distinguish it from a tested result.

The main setup example is inbox management. Explain projects before agents and runs. Keep the path from project creation to its first result short. Use feature examples for different needs, including scheduled reviews, event-driven work, approvals, and team access.

Keep prices and allowances in the app. Use implementation and verified UI behavior for product claims. The external articles are style references, not sources for Pump Up behavior or text to reproduce.

## Sources of product truth

Product messaging comes from the Commercial workspace:

- [Launch plan — canonical story](https://app.notion.com/p/3e47e751ef3380288e46c638df6bbfe3): work outgrows chat; apps make parallel agent work visible and actionable. Personal work and business work are both in scope.
- [Launch threads and demos](https://app.notion.com/p/3e47e751ef338019bd03d3dc4f0f2ae4): show the job, how it runs, where a person acts, and what they can customize. The search-agent example explains parallel work and individual review.
- [Onboarding & Templates v2](https://app.notion.com/p/4007e751ef3380dcb3bcd305ccf97769): get a useful first result; introduce approvals, Slack, and teammates where useful. Planned template functionality must be checked against shipped code.

Use these sources for the product's scope and reason to use it. Use code and the verified app for capability claims. Use Stripe and Notion Help for prose and grammar. The introduction needs no approval flowchart; specific request behavior belongs in the Inbox guide.

Use implementation and the installed Pump Up PWA to check labels and behavior. Internal current-state notes are a useful index, but some still describe retired MCP authoring tools.

| Public pages | Implementation to recheck |
| --- | --- |
| Getting started, build a project | `frontend/src/ui/screens/newproject/`, `frontend/src/ui/screens/projects/ProjectChatScreen.tsx`; `assistant`; `backend/core/src/main/jte-prompts/prompts/chat/plan.jte`; tables: `frontend/src/ui/screens/tables/`, `backend/core/src/main/java/pumpup/domain/data/TableService.java` |
| Instructions, workflow | `backend/core/src/main/java/pumpup/domain/project/ProjectTypes.java`; `frontend/src/ui/screens/agents/AgentWorkflow.tsx` |
| Context and uploads | `frontend/src/services/uploads.ts`; `backend/core/src/main/java/pumpup/core/upload/ContentTypes.java`; `tech-docs/current/upload.md` |
| Start, track, stop and resume | `frontend/src/ui/screens/agents/{StartRunForm,SessionView,SessionActionsViewModel}.tsx`, `sessionDisplay.ts`, `frontend/src/ui/screens/forms/`; `tech-docs/current/frontend-screens.md` |
| Inbox | `frontend/src/ui/screens/agents/RequestViewModel.ts`, `FieldInput.tsx`; `tech-docs/current/data-event-design.md` |
| Schedules | `assistant`; `tech-docs/current/triggers.md` (its authoring-surface wording is stale) |
| Connections and secrets | `frontend/src/ui/screens/settings/{mcp,secrets}/`; `ProjectBuildTools.updateProjectConnections`; `tech-docs/current/{mcp-client,secrets}.md` (both have stale MCP-tool references) |
| Skills | `frontend/src/ui/screens/settings/skills/`, `frontend/src/ui/screens/newproject/SkillCards.tsx`; `tech-docs/current/skills.md` |
| Team | `backend/core/src/main/java/pumpup/infra/auth/ProjectAccess.java`; `tech-docs/current/auth.md` |
| Notifications and billing | `frontend/src/ui/screens/settings/`; `tech-docs/current/{notifications,billing}.md` |
| Webhook reference | `backend/core/src/main/java/pumpup/core/hitl/WebhookTriggerService.java`; `frontend/src/ui/screens/agents/AgentTriggers.tsx` |

The old help site at <https://docs.pumpup.com> supplied article topics and legacy URLs. Its first-app guide still starts with an external assistant; the current product builds in the project's Chat. Keep the new onboarding path based on current code.

## Website and documentation audit — 2026-10-23

Compared the live homepage, template entry point, and platform index with the current docs and implementation. Kept the inbox-management example and conversational setup path. Fixed landing-page wording that still implied manual agent design; added the Gmail/admin prerequisites, a visible illustrative result and no-request path in the quickstart; connected website template discovery to Chat without claiming an import feature; explained reusable code and the difference between platform examples and built-in connections. Billing amounts on the website match `frontend/src/ui/screens/settings/billing/plans.ts`; public docs intentionally explain behavior and point to the app for prices.

Unresolved before calling the docs fully verified:

- The website still says “with your assistant” in its template and final signup copy. Current project authoring is in the project's Chat. Fix the website separately; do not restore retired authoring instructions to the docs.
- The website promises a first app in 30 seconds. No timed onboarding test supports that claim in this audit. Avoid repeating the time claim in docs.
- The quickstart still needs a complete recorded walkthrough with a demonstration mailbox, including connection, first run, request where applicable, and output.
- Product screenshots and a short demo should come from that verified walkthrough. The output table is explicitly illustrative.
