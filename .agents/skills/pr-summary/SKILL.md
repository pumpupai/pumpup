---
name: pr-summary
description: Summarize the changes, comments, and changed files in a pull request. Use when the user asks for a PR summary.
context: fork
agent: Explore
allowed-tools: Bash(gh:*)
---

## Pull request context

- PR diff: !`gh pr diff`
- PR comments: !`gh pr view --comments`
- Changed files: !`gh pr diff --name-only`

## Your task

Summarize this pull request — its intent and the delivered changes, concisely.
