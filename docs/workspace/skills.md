---
title: "Manage skills"
description: "Choose which skills appear in the workspace and import custom skills from public GitHub repositories."
---

A **skill** packages a repeatable job as a `SKILL.md` file with optional reference material and Python scripts. **Assistant** uses it to build a workflow around your tools and approval rules.

## Start a workflow from a skill

Select **Build new project** and [choose a skill](../examples/skills.md) under **Start from a skill**. When you approve the plan, Assistant saves the instructions and any scripts the agents need in the project.

Agents use the project's copy on each run. Updating the source skill doesn't change an existing project. To improve how an agent handles a case, [review a run with Assistant](../build/projects.md#improve-and-change-a-workflow).

[Browse Pump Up skills on GitHub](https://github.com/pumpupai/agentic-company-skills)

## Turn curated skills on or off

Organization admins manage skills for the whole workspace. Anyone in the organization can see which skills are on. Skills from Pump Up are on by default.

1. Open **Workspace menu** > **Workspace settings** > **Skills**.
2. Select a team tab, such as Marketing or Finance.
3. Use the switch beside a skill to turn it on or off.

## Add a custom skill from GitHub

Only organization admins can add or remove custom skills. Choose a repository you trust. Pump Up follows its default branch and refreshes its copy automatically. Updates can take several hours to appear.

1. Open **Workspace settings** > **Skills** > **Custom**.
2. Select **Add custom skill**.
3. In **Repository URL**, enter the public repository address, such as `https://github.com/your-org/skills`. Use the repository root.
4. In **Skill name**, enter the folder name or the name in `SKILL.md`.
5. Select **Add**.

If Pump Up rejects the skill, check that the repository is public and the folder exists. The `SKILL.md` file needs a name and description. The `scripts/` folder can contain only `.py` files. The skill's key must be unique.

To remove the skill, select **Remove** beside it on the **Custom** tab.

## See also

- [Build and change an app](../build/projects.md)
- [Add files and context](../build/context.md)
