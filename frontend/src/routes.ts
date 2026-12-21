import * as R from "remeda";

/// The `?session=` selection param — one name shared by the href builders below and every
/// useQueryFilters reader/writer, so a rename can't silently miss a site.
export const SESSION_PARAM = "session";

/// The Board's `?step=` param: the column to scroll to and mark, as the Agents page's step tags link it.
export const STEP_PARAM = "step";

/// The new-project page's `?idea=` param: the marketing site's text box sends the visitor's idea in it.
export const NEW_PROJECT_IDEA_PARAM = "idea";

/// `path?query` with URLSearchParams doing the encoding — no hand-joined query strings. Null/empty
/// values are dropped; with nothing left, the result is just the path.
function withQuery(path: string, params: Record<string, string | null | undefined>): string {
  const qs = new URLSearchParams(R.pickBy(params, R.isTruthy)).toString();
  return qs ? `${path}?${qs}` : path;
}

/// Single source of truth for project URL paths — hand-built hrefs go through here so they can't drift
/// from the patterns Router.tsx matches. Path segments are template literals because wouter has no
/// reverse-routing helper; query strings go through `withQuery`.
export const routes = {
  /// Every plain sign-in lands here; it redirects to the new-project page.
  home: "/",
  /// Where an MCP consent lands, in its popup, with no app shell. `ConnectLandingController` redirects here.
  connectDone: "/connect/done",
  /// Build a new project from the user's own idea; a workspace with no projects lands here.
  newProject: "/projects/new",
  /// The project's chat — the page a project opens on.
  project: (projectId: string) => `/projects/${projectId}`,
  /// The Inbox scoped to one project's waiting runs.
  projectInbox: (projectId: string) => `/projects/${projectId}/inbox`,
  /// The Inbox's Notifications tab: the project's agent notes.
  projectInboxNotifications: (projectId: string) => `/projects/${projectId}/inbox/notifications`,
  /// The project's Inbox with one waiting run open.
  projectInboxSession: (projectId: string, sessionId: string) =>
    withQuery(`/projects/${projectId}/inbox`, { [SESSION_PARAM]: sessionId }),
  /// What the project does: its summary, then each agent with how its runs start.
  projectPlaybook: (projectId: string) => `/projects/${projectId}/agents`,
  /// How the project's runs start: its schedules and webhooks.
  projectTriggers: (projectId: string) => `/projects/${projectId}/triggers`,
  /// The project's forms, each opening its fill page.
  projectForms: (projectId: string) => `/projects/${projectId}/forms`,
  /// One form's fill page; submitting it starts a run.
  projectForm: (projectId: string, formId: string) => `/projects/${projectId}/forms/${formId}`,
  /// The files the project's agents published, newest first.
  projectResults: (projectId: string) => `/projects/${projectId}/results`,
  /// The project's tables, one picked at a time, view only.
  projectTables: (projectId: string) => `/projects/${projectId}/tables`,
  projectSettings: (projectId: string) => `/projects/${projectId}/settings`,
  projectConnections: (projectId: string) => `/projects/${projectId}/connections`,
  /// The agent's Overview tab.
  agent: (projectId: string, agentId: string) => `/projects/${projectId}/agents/${agentId}`,
  /// The agent's Progress tab — its Board/List.
  agentProgress: (projectId: string, agentId: string) => `/projects/${projectId}/agents/${agentId}/progress`,
  /// The agent's Board with one step's column scrolled into view and marked (`?step=`).
  agentProgressStep: (projectId: string, agentId: string, stepId: string) =>
    withQuery(`/projects/${projectId}/agents/${agentId}/progress`, { [STEP_PARAM]: stepId }),
  agentInstructions: (projectId: string, agentId: string) => `/projects/${projectId}/agents/${agentId}/instructions`,
  agentSettings: (projectId: string, agentId: string) => `/projects/${projectId}/agents/${agentId}/settings`,
  /// Canonical run link — the run's full page.
  run: (projectId: string, agentId: string, runId: string) => `/projects/${projectId}/agents/${agentId}/runs/${runId}`,
  logs: (q?: { projectId?: string; agentId?: string; runId?: string }) => withQuery("/logs", q ?? {}),
  settings: (section = "account") => `/settings/${section}`,
} as const;

/// The SPA's top-level sections, as `Router.tsx` matches them; other paths are the backend's.
const APP_SECTIONS = ["", "projects", "logs", "settings"];

/// The path is one of our pages, not a backend URL on the same origin.
export function isAppPath(pathname: string): boolean {
  return APP_SECTIONS.includes(pathname.split("/")[1] ?? "");
}
