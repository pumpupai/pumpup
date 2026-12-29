---
title: "Team and access"
description: "Invite people to your organization, give them access to a project, and choose who can change it."
---

Inviting someone to your organization gives them an account. To let them see a project, answer requests, or receive run notifications, a project owner must also add them to the project.

## Roles and permissions

Your organization role and your role in each project are separate. For example, an organization admin can connect PostHog to the workspace. A project owner decides whether the project uses that connection.

| Role | What the role allows |
| --- | --- |
| Organization member | Create a project and become its first owner |
| Organization admin | Invite people, manage workspace connections, secrets, skills, Slack, and billing, and take ownership of a project |
| Project member | View runs, results, and tables. Start, stop, and resume runs. Submit forms and answer Inbox requests. |
| Project owner | Do everything a project member can do. Manage access, change the workflow and its connections, upload context files, and delete runs, agents, or the project. |

An organization admin needs project membership to work on runs and project ownership to change the setup. Each project must have at least one owner.

## Invite people to your organization

Only organization admins can send invitations.

1. Open **Workspace menu** at the top left. On a phone, select your avatar.
2. Select **Invite and manage members**. You can also open **Workspace settings** > **Members**.
3. Enter the person's email address, choose an organization role, and send the invitation.

## Add someone to a project

Only project owners can manage the project team.

1. Open **Project settings** > **Settings**.
2. Under **General** > **Team**, find the person in **Add a person from your organization**.
3. Select **Add**.
4. If the person needs to change the project, turn on **Owner** in their row.

To remove someone's access, select **Remove** in their row. If they are the only owner, make another member an owner first.

## Collaborate in Assistant

Everyone in the project shares one **Assistant** conversation. Each message shows who sent it and when.

Members can ask about a run, query a table, start or stop runs, and answer Inbox requests. Owners can also change the project's agents, instructions, tables, forms, schedules, and connections.

Select **Stop** while Assistant replies to interrupt it. Changes that Assistant has already made stay in place.

## Take over a project

If the owners are unavailable, an organization admin can join the project as an owner.

1. Open **Workspace menu** > **Workspace settings** > **Projects**.
2. Find the project and check its current owners.
3. Select **Make me owner** and confirm.

Existing owners keep their roles unless you change them under **Team**.

## See also

- [Notifications and Slack](./notifications.md)
- [Connect services](../connections/services.md)
- [Troubleshooting](../help/troubleshooting.md)
