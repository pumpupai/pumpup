---
title: "Skills"
description: "Give Assistant ready-made know-how for common jobs, from a curated library or your own GitHub repository."
featurebase_id: "5385344"
---

A skill is a folder of instructions, references, and scripts for one kind of job, such as SEO audits or invoice checks. When **Assistant** builds a project, it reads the skills your organization has turned on and uses them to write better instructions and workflows. It can also copy a skill's Python scripts into your agents.

Skills apply to every project in your organization. Your agents don't read skills; they get what Assistant builds from them.

## Turn skills on and off

Open **Settings** and select **Skills**. Skills are grouped by team, such as Marketing or Finance. Pump Up's own skills are on by default.

Only an org admin can turn a skill on or off. Everyone else sees which skills are on.

## Add your own skill

1. In **Settings › Skills**, open the **Custom** tab and select **Add custom skill**.
2. Paste the GitHub repository URL, for example `https://github.com/your-org/skills`.
3. Enter the skill's name: its folder name, or the name in its `SKILL.md`.

The repository must be public. A skill is declined if it has no name or description, or if it has scripts that aren't Python.

A skill follows its repository, so Assistant picks up changes to it within a few hours. Add skills only from repositories you trust.

## Start a project from a skill

The **New project** page shows a card for each of Pump Up's skills that is turned on. Select one to start a project, and Assistant builds it with that skill.
