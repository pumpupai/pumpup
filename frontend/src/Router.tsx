import { type ComponentType, Suspense } from "react";
import { Redirect, Route, Switch } from "wouter";
import { lazyNamed } from "@/common/lazyNamed";
import { parseObjectId } from "@/common/utils";
import { routes } from "@/routes";
import { NotFoundScreen } from "@/ui/screens/error/not-found/NotFoundScreen";

/// Each screen is its own chunk, fetched on first visit to its route.
const AgentDetailScreen = lazyNamed(() => import("@/ui/screens/agents/AgentDetailScreen"), "AgentDetailScreen");
const RunScreen = lazyNamed(() => import("@/ui/screens/agents/RunScreen"), "RunScreen");
const ProjectChatScreen = lazyNamed(() => import("@/ui/screens/projects/ProjectChatScreen"), "ProjectChatScreen");
const ProjectConnectionsScreen = lazyNamed(
  () => import("@/ui/screens/projects/ProjectConnectionsScreen"),
  "ProjectConnectionsScreen",
);
const ProjectSettingsScreen = lazyNamed(
  () => import("@/ui/screens/projects/ProjectSettingsScreen"),
  "ProjectSettingsScreen",
);
const LogViewerScreen = lazyNamed(() => import("@/ui/screens/audit/LogViewerScreen"), "LogViewerScreen");
const FormsScreen = lazyNamed(() => import("@/ui/screens/forms/FormsScreen"), "FormsScreen");
const FormFillScreen = lazyNamed(() => import("@/ui/screens/forms/FormFillScreen"), "FormFillScreen");
const PlaybookScreen = lazyNamed(() => import("@/ui/screens/playbook/PlaybookScreen"), "PlaybookScreen");
const TriggersScreen = lazyNamed(() => import("@/ui/screens/triggers/TriggersScreen"), "TriggersScreen");
const TablesScreen = lazyNamed(() => import("@/ui/screens/tables/TablesScreen"), "TablesScreen");
const ResultsScreen = lazyNamed(() => import("@/ui/screens/results/ResultsScreen"), "ResultsScreen");
const InboxScreen = lazyNamed(() => import("@/ui/screens/inbox/InboxScreen"), "InboxScreen");
const NewProjectScreen = lazyNamed(() => import("@/ui/screens/newproject/NewProjectScreen"), "NewProjectScreen");
const SettingsScreen = lazyNamed(() => import("@/ui/screens/settings/SettingsScreen"), "SettingsScreen");

/// A project-scoped route — validates `:projectId` before rendering, as `AgentRoute` does for its two ids; passes `:tab` on.
function ProjectRoute(p: { path: string; screen: ComponentType<{ projectId: string; tab?: string }> }) {
  const { screen: Screen } = p;
  return (
    <Route path={p.path}>
      {(params) => {
        // wouter only types params off a literal path; every caller's pattern declares `:projectId`.
        const projectId = parseObjectId((params as { projectId?: string }).projectId);
        return projectId ? <Screen projectId={projectId} tab={(params as { tab?: string }).tab} /> : <NotFoundScreen />;
      }}
    </Route>
  );
}

/// A form's route — validates `:projectId` and `:formId`, as `AgentRoute` does for its two ids.
function FormRoute(p: { path: string; screen: ComponentType<{ projectId: string; formId: string }> }) {
  const { screen: Screen } = p;
  return (
    <Route path={p.path}>
      {(params) => {
        // wouter only types params off a literal path; the caller's pattern declares both ids.
        const ids = params as { projectId?: string; formId?: string };
        const projectId = parseObjectId(ids.projectId);
        const formId = parseObjectId(ids.formId);
        return projectId && formId ? <Screen formId={formId} projectId={projectId} /> : <NotFoundScreen />;
      }}
    </Route>
  );
}

/// An agent-scoped route — validates `:projectId` and `:agentId` before rendering (the project has no
/// error boundary, so a junk id must land on NotFound, not white-screen). <Switch> matches on this
/// component's `path` prop exactly as it would a plain <Route>.
function AgentRoute(p: { path: string; screen: ComponentType<{ projectId: string; agentId: string }> }) {
  const { screen: Screen } = p;
  return (
    <Route path={p.path}>
      {(params) => {
        // wouter only types params off a literal path; every caller's pattern declares both ids.
        const ids = params as { projectId?: string; agentId?: string };
        const projectId = parseObjectId(ids.projectId);
        const agentId = parseObjectId(ids.agentId);
        return projectId && agentId ? <Screen agentId={agentId} projectId={projectId} /> : <NotFoundScreen />;
      }}
    </Route>
  );
}

/// A run-scoped route — validates all three ids, as `AgentRoute` does for its two.
function RunRoute(p: { path: string; screen: ComponentType<{ projectId: string; agentId: string; runId: string }> }) {
  const { screen: Screen } = p;
  return (
    <Route path={p.path}>
      {(params) => {
        // wouter only types params off a literal path; every caller's pattern declares all three ids.
        const ids = params as { projectId?: string; agentId?: string; runId?: string };
        const projectId = parseObjectId(ids.projectId);
        const agentId = parseObjectId(ids.agentId);
        const runId = parseObjectId(ids.runId);
        return projectId && agentId && runId ? (
          <Screen agentId={agentId} projectId={projectId} runId={runId} />
        ) : (
          <NotFoundScreen />
        );
      }}
    </Route>
  );
}

export function Router() {
  // Inside the shell, so the navbar stays put while a screen's chunk loads.
  return (
    <Suspense fallback={null}>
      <Switch>
        {/* `/` has no page of its own: it opens the new-project page. */}
        <Route path="/">{() => <Redirect replace to={routes.newProject} />}</Route>
        {/* Before `/projects/:projectId`, which would take "new" as an id. */}
        <Route path="/projects/new">{() => <NewProjectScreen />}</Route>
        {/* The project opens on its chat. */}
        <ProjectRoute path="/projects/:projectId" screen={ProjectChatScreen} />
        {/* Requests or Notifications — the screen takes the tab from the path. */}
        <ProjectRoute path="/projects/:projectId/inbox/:tab?" screen={InboxScreen} />
        <ProjectRoute path="/projects/:projectId/agents" screen={PlaybookScreen} />
        <ProjectRoute path="/projects/:projectId/triggers" screen={TriggersScreen} />
        <ProjectRoute path="/projects/:projectId/forms" screen={FormsScreen} />
        <FormRoute path="/projects/:projectId/forms/:formId" screen={FormFillScreen} />
        <ProjectRoute path="/projects/:projectId/results" screen={ResultsScreen} />
        <ProjectRoute path="/projects/:projectId/tables" screen={TablesScreen} />
        <ProjectRoute path="/projects/:projectId/connections" screen={ProjectConnectionsScreen} />
        <ProjectRoute path="/projects/:projectId/settings" screen={ProjectSettingsScreen} />
        <RunRoute path="/projects/:projectId/agents/:agentId/runs/:runId" screen={RunScreen} />
        {/* Overview, Progress, Instructions or Settings — the screen reads the tab off the path. */}
        <AgentRoute path="/projects/:projectId/agents/:agentId/:tab?" screen={AgentDetailScreen} />
        <Route path="/logs">{() => <LogViewerScreen />}</Route>
        <Route nest path="/settings">
          <SettingsScreen />
        </Route>
        <Route component={NotFoundScreen} />
      </Switch>
    </Suspense>
  );
}
