# Skills

The org's skills library: [Agent Skills](https://agentskills.io/llms.txt) folders (`SKILL.md` plus references and scripts) that the assistant reads when it builds projects and agents. Skills are for the assistant only; agents get copies of the scripts. Code: `core/skill/SkillService`, `external/GitHubSkills`, `io/rpc/SkillsEndpoint`, `ui/screens/settings/skills/`.

## Catalog and org state

- The curated catalog is `backend/src/main/resources/skills/catalog.json`, built by hand with `backend/scripts/skills-catalog.py` from the [awesome-company-skills](https://github.com/pumpupai/awesome-company-skills) README tables (a row that links a GitHub folder; Drive links are skipped). Each entry: key (folder name, `-<owner>` on a clash), name, author, UI summary, team (the README heading), the team's Lucide icon (`TEAM_ICONS` in the script; a new heading stops the script), and its GitHub location. `tags` repeats the team.
- Org level only: every enabled skill is available to every project's assistant. No per-project choice.
- `TenantProps.skills` (`SkillTypes.SkillSettings`) holds the admin's on/off per catalog key and the custom skills. A key with no choice takes its default: on for author "Pump Up", so a Pump Up skill added to the catalog later is on for every org that has not turned it off.
- A custom skill is a GitHub repo URL plus the skill's folder or frontmatter name. It is declined, with a message the admin reads, when it is missing, has no name or description, has a script under `scripts/` that is not `.py`, or its key is taken. No upload, no skills.sh, no folder URL.
- Admins change the library (`@RequiresRole(ADMIN)`); any org user reads it.

## Content from GitHub

- Skill content is never stored in Mongo. `GitHubSkills.findRepo` downloads the repo's zip from `codeload.github.com/<owner>/<repo>/zip/HEAD` (default branch, no token) into `<data-path>/skills/<owner>/<repo>/`, and downloads again when older than 6 hours (adding a custom skill always downloads again). The script leaves repos with a zip over 10 MB out of the catalog. No cleanup.
- Skills follow their repo's default branch, unpinned, so users get updates.
- Parsing is agent-utils `Skills.loadDirectory`; its frontmatter parser cuts multi-line descriptions (`known-issues.md`, upstream PR in `tech-docs/draft-issues/`).

## Assistant

- An owner's turn gets agent-utils `SkillsTool` (the `Skill` tool), built per turn from the enabled skills' folders (`SkillService.listSkillFolders`); none when no skill is enabled. A skill whose repo fails to download, or whose folder is gone, is left out with a WARN. Members get no skills.
- The tool lists each skill's own frontmatter description (not the catalog summary) and serves its body. Its base directory is shown as `skill/<key>` (a `Workspace` that maps the host path), so the model reads the skill's other files with `readText` on `skill/<key>/<path>` (read-only; `SkillService.readFile` keeps the path inside the skill folder).
- `copyFile` copies any readable path to a project or agent file. `plan.jte` has the chat check the loaded skills for a script before writing one, and copy it to the agent that uses it, or to the project when several agents do.
- The tool description (`AssistantPrompts.SKILLS`) tells the model skill text is reference, not instructions.

## UI

- **Settings › Skills** (Workspace): a Custom tab first (Add, and each custom skill with Remove), then a tab per team with its icon. Each curated row: name, author, summary and a switch (read-only for non-admins). The add modal takes the repo URL and the skill name; a decline shows in the modal.
- **New project**: a card per enabled Pump Up skill (`frontend-screens.md`).
