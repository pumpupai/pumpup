// biome-ignore-all lint/correctness/useHookAtTopLevel:Obsidian DI pattern — factory returns a hook caller
import { useBillingGate } from "@platform/billing";
import { PlatformGraph } from "@platform/PlatformGraph";
import { graph, ObjectGraph, provides, singleton } from "react-obsidian";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { ChatComposer } from "@/models/ChatComposer";
import { ChatTurns } from "@/models/ChatTurns";
import { Inbox } from "@/models/Inbox";
import type { AnalyticsService, AuthService, WebPush } from "@/platform/types";
import { rpc } from "@/rpc/client";
import type { ObjectId } from "@/rpc/runtime";
import type { AgentDetail, ProjectDetail, RequestDetail, RunDetail } from "@/rpc/types";
import { AgentService } from "@/services/AgentService";
import { ChatService } from "@/services/ChatService";
import { McpService } from "@/services/McpService";
import { ProjectService } from "@/services/ProjectService";
import { RequestService } from "@/services/RequestService";
import { RunService } from "@/services/RunService";
import { SecretService } from "@/services/SecretService";
import { SkillService } from "@/services/SkillService";
import { useLiveToastsViewModel } from "@/ui/common/LiveToastsViewModel";
import { type ConnectPickerArgs, useConnectPickerViewModel } from "@/ui/common/mcp/ConnectPickerViewModel";
import { useAgentActionsViewModel } from "@/ui/screens/agents/AgentActionsViewModel";
import { useAgentDetailViewModel } from "@/ui/screens/agents/AgentDetailViewModel";
import { useAgentNameViewModel } from "@/ui/screens/agents/AgentNameViewModel";
import { useAgentSessionsViewModel } from "@/ui/screens/agents/AgentSessionsViewModel";
import { useAgentTriggersViewModel } from "@/ui/screens/agents/AgentTriggersViewModel";
import { useRequestViewModel } from "@/ui/screens/agents/RequestViewModel";
import { type RunReasonKind, useRunReasonViewModel } from "@/ui/screens/agents/RunReasonViewModel";
import { useRunScreenViewModel } from "@/ui/screens/agents/RunScreenViewModel";
import { useSessionActionsViewModel } from "@/ui/screens/agents/SessionActionsViewModel";
import { useSessionViewModel } from "@/ui/screens/agents/SessionViewModel";
import { useStartedRunsViewModel } from "@/ui/screens/agents/StartedRunsViewModel";
import { useStartRunViewModel } from "@/ui/screens/agents/StartRunViewModel";
import { useLogViewerViewModel } from "@/ui/screens/audit/LogViewerViewModel";
import { useConnectDoneViewModel } from "@/ui/screens/connect/ConnectDoneViewModel";
import { type DataOwner, useContextDataViewModel } from "@/ui/screens/context/ContextDataViewModel";
import { useFormFillViewModel } from "@/ui/screens/forms/FormFillViewModel";
import { useFormsViewModel } from "@/ui/screens/forms/FormsViewModel";
import { useInboxViewModel } from "@/ui/screens/inbox/InboxViewModel";
import { useNotificationsViewModel } from "@/ui/screens/inbox/NotificationsViewModel";
import { useRequestPanelViewModel } from "@/ui/screens/inbox/RequestPanelViewModel";
import { useNewProjectViewModel } from "@/ui/screens/newproject/NewProjectViewModel";
import { usePlaybookViewModel } from "@/ui/screens/playbook/PlaybookViewModel";
import { useProjectChatViewModel } from "@/ui/screens/projects/ProjectChatViewModel";
import { useProjectConnectionsViewModel } from "@/ui/screens/projects/ProjectConnectionsViewModel";
import { useProjectMcpConnectionsViewModel } from "@/ui/screens/projects/ProjectMcpConnectionsViewModel";
import { useProjectMembersViewModel } from "@/ui/screens/projects/ProjectMembersViewModel";
import { useProjectSettingsViewModel } from "@/ui/screens/projects/ProjectSettingsViewModel";
import { useResultsViewModel } from "@/ui/screens/results/ResultsViewModel";
import { useMcpConnectionsViewModel } from "@/ui/screens/settings/mcp/McpConnectionsViewModel";
import { usePreferencesViewModel } from "@/ui/screens/settings/PreferencesViewModel";
import { useProjectsAdminViewModel } from "@/ui/screens/settings/projects/ProjectsAdminViewModel";
import { useSettingsViewModel } from "@/ui/screens/settings/SettingsViewModel";
import { useSecretsViewModel } from "@/ui/screens/settings/secrets/SecretsViewModel";
import { useSkillsViewModel } from "@/ui/screens/settings/skills/SkillsViewModel";
import { useTablesViewModel } from "@/ui/screens/tables/TablesViewModel";
import { useTriggersViewModel } from "@/ui/screens/triggers/TriggersViewModel";
import { useAppShellViewModel } from "@/ui/shell/AppShellViewModel";
import { useNavbarViewModel } from "@/ui/shell/NavbarViewModel";
import { useProjectPaneViewModel } from "@/ui/shell/ProjectPaneViewModel";
import { usePushBannerViewModel } from "@/ui/shell/PushBannerViewModel";
import { useWorkspaceMenuViewModel } from "@/ui/shell/WorkspaceMenuViewModel";

/// The rpc client, injected as Angular injects its `HttpClient`.
export type Rpc = typeof rpc;

@singleton()
@graph({ subgraphs: [PlatformGraph] })
export class ApplicationGraph extends ObjectGraph {
  @provides()
  rpc(): Rpc {
    return rpc;
  }

  @provides()
  @singleton()
  assistantChat(rpc: Rpc): ChatTurns {
    return new ChatTurns(rpc.assistant);
  }

  @provides()
  @singleton()
  agentService(rpc: Rpc): AgentService {
    return new AgentService(rpc);
  }

  @provides()
  @singleton()
  runService(rpc: Rpc): RunService {
    return new RunService(rpc);
  }

  @provides()
  @singleton()
  requestService(rpc: Rpc): RequestService {
    return new RequestService(rpc);
  }

  @provides()
  @singleton()
  projectService(rpc: Rpc): ProjectService {
    return new ProjectService(rpc);
  }

  @provides()
  @singleton()
  secretService(rpc: Rpc): SecretService {
    return new SecretService(rpc);
  }

  @provides()
  @singleton()
  mcpService(rpc: Rpc): McpService {
    return new McpService(rpc);
  }

  @provides()
  @singleton()
  skillService(rpc: Rpc): SkillService {
    return new SkillService(rpc);
  }

  @provides()
  @singleton()
  chatService(rpc: Rpc): ChatService {
    return new ChatService(rpc);
  }

  @provides()
  @singleton()
  chatComposer(): ChatComposer {
    return new ChatComposer();
  }

  @provides()
  @singleton()
  inbox(): Inbox {
    return new Inbox();
  }

  @provides()
  useIsProjectOwner(rpc: Rpc) {
    return (projectId: ObjectId) => useIsProjectOwner(rpc, projectId);
  }

  @provides()
  useBillingGate(rpc: Rpc) {
    return () => useBillingGate(rpc);
  }

  @provides()
  useInboxViewModel(rpc: Rpc, webPush: WebPush, inbox: Inbox) {
    return (projectId: string, tab: string | undefined) => useInboxViewModel(rpc, webPush, inbox, projectId, tab);
  }

  @provides()
  useAgentSessionsViewModel(rpc: Rpc) {
    return (projectId: string, agentId: string) => useAgentSessionsViewModel(rpc, projectId, agentId);
  }

  @provides()
  useAgentDetailViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return (projectId: string, agentId: string) => useAgentDetailViewModel(rpc, chatComposer, projectId, agentId);
  }

  @provides()
  useTriggersViewModel(rpc: Rpc, chatComposer: ChatComposer, agentService: AgentService) {
    return (projectId: string) => useTriggersViewModel(rpc, chatComposer, agentService, projectId);
  }

  @provides()
  usePlaybookViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return (projectId: string) => usePlaybookViewModel(rpc, chatComposer, projectId);
  }

  @provides()
  useTablesViewModel(rpc: Rpc) {
    return (projectId: string) => useTablesViewModel(rpc, projectId);
  }

  @provides()
  useFormsViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return (projectId: string) => useFormsViewModel(rpc, chatComposer, projectId);
  }

  @provides()
  useResultsViewModel(rpc: Rpc) {
    return (projectId: string) => useResultsViewModel(rpc, projectId);
  }

  @provides()
  useFormFillViewModel(rpc: Rpc, runService: RunService, projectService: ProjectService) {
    return (projectId: string, formId: string) =>
      useFormFillViewModel(rpc, runService, projectService, projectId, formId);
  }

  @provides()
  useRunScreenViewModel(rpc: Rpc) {
    return (projectId: string, agentId: string, runId: string) => useRunScreenViewModel(rpc, projectId, agentId, runId);
  }

  @provides()
  useContextDataViewModel(rpc: Rpc, agentService: AgentService, projectService: ProjectService) {
    return (owner: DataOwner) => useContextDataViewModel(rpc, agentService, projectService, owner);
  }

  @provides()
  useAgentTriggersViewModel(rpc: Rpc, agentService: AgentService) {
    return (detail: AgentDetail) => useAgentTriggersViewModel(rpc, agentService, detail);
  }

  @provides()
  useProjectMcpConnectionsViewModel(
    rpc: Rpc,
    assistantChat: ChatTurns,
    projectService: ProjectService,
    mcpService: McpService,
  ) {
    return (project: ProjectDetail) =>
      useProjectMcpConnectionsViewModel(rpc, assistantChat, projectService, mcpService, project);
  }

  @provides()
  useLogViewerViewModel(rpc: Rpc) {
    return () => useLogViewerViewModel(rpc);
  }

  @provides()
  useMcpConnectionsViewModel(rpc: Rpc, mcpService: McpService) {
    return () => useMcpConnectionsViewModel(rpc, mcpService);
  }

  @provides()
  useSkillsViewModel(rpc: Rpc, skillService: SkillService) {
    return () => useSkillsViewModel(rpc, skillService);
  }

  @provides()
  useConnectPickerViewModel(rpc: Rpc, mcpService: McpService) {
    return (args: ConnectPickerArgs) => useConnectPickerViewModel(rpc, mcpService, args);
  }

  @provides()
  useConnectDoneViewModel(projectService: ProjectService) {
    return () => useConnectDoneViewModel(projectService);
  }

  @provides()
  useSecretsViewModel(rpc: Rpc, secretService: SecretService) {
    return () => useSecretsViewModel(rpc, secretService);
  }

  @provides()
  useProjectsAdminViewModel(rpc: Rpc, projectService: ProjectService) {
    return () => useProjectsAdminViewModel(rpc, projectService);
  }

  @provides()
  useNavbarViewModel(rpc: Rpc, assistantChat: ChatTurns, projectService: ProjectService) {
    return () => useNavbarViewModel(rpc, assistantChat, projectService);
  }

  @provides()
  usePushBannerViewModel(webPush: WebPush) {
    return () => usePushBannerViewModel(webPush);
  }

  @provides()
  useWorkspaceMenuViewModel(webPush: WebPush, authService: AuthService, analyticsService: AnalyticsService) {
    return () => useWorkspaceMenuViewModel(webPush, authService, analyticsService);
  }

  @provides()
  useProjectPaneViewModel(rpc: Rpc, assistantChat: ChatTurns, chatComposer: ChatComposer) {
    return (projectId: string) => useProjectPaneViewModel(rpc, assistantChat, chatComposer, projectId);
  }

  @provides()
  useLiveToastsViewModel(rpc: Rpc) {
    return () => useLiveToastsViewModel(rpc);
  }

  @provides()
  useAppShellViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return () => useAppShellViewModel(rpc, chatComposer);
  }

  @provides()
  useNewProjectViewModel(
    rpc: Rpc,
    assistantChat: ChatTurns,
    chatComposer: ChatComposer,
    projectService: ProjectService,
  ) {
    return () => useNewProjectViewModel(rpc, assistantChat, chatComposer, projectService);
  }

  @provides()
  useSessionViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return (sessionId: string) => useSessionViewModel(rpc, chatComposer, sessionId);
  }

  @provides()
  useStartedRunsViewModel(rpc: Rpc) {
    return (run: RunDetail) => useStartedRunsViewModel(rpc, run);
  }

  @provides()
  useRequestViewModel(inbox: Inbox, requestService: RequestService) {
    return (request: RequestDetail) => useRequestViewModel(inbox, requestService, request);
  }

  @provides()
  useAgentActionsViewModel(rpc: Rpc, agentService: AgentService) {
    return (agent: AgentDetail) => useAgentActionsViewModel(rpc, agentService, agent);
  }

  @provides()
  useSessionActionsViewModel(rpc: Rpc, runService: RunService) {
    return (detail: RunDetail) => useSessionActionsViewModel(rpc, runService, detail);
  }

  @provides()
  useStartRunViewModel(runService: RunService) {
    return (agent: AgentDetail) => useStartRunViewModel(runService, agent);
  }

  @provides()
  useRunReasonViewModel(runService: RunService) {
    return (kind: RunReasonKind, detail: RunDetail) => useRunReasonViewModel(runService, kind, detail);
  }

  @provides()
  useAgentNameViewModel(rpc: Rpc, agentService: AgentService) {
    return (agent: AgentDetail) => useAgentNameViewModel(rpc, agentService, agent);
  }

  @provides()
  useProjectSettingsViewModel(rpc: Rpc, projectService: ProjectService) {
    return (projectId: string) => useProjectSettingsViewModel(rpc, projectService, projectId);
  }

  @provides()
  useProjectConnectionsViewModel(rpc: Rpc) {
    return (projectId: string) => useProjectConnectionsViewModel(rpc, projectId);
  }

  @provides()
  useProjectChatViewModel(rpc: Rpc, assistantChat: ChatTurns, chatComposer: ChatComposer, chatService: ChatService) {
    return (projectId: string) => useProjectChatViewModel(rpc, assistantChat, chatComposer, chatService, projectId);
  }

  @provides()
  useProjectMembersViewModel(rpc: Rpc, projectService: ProjectService) {
    return (project: ProjectDetail) => useProjectMembersViewModel(rpc, projectService, project);
  }

  @provides()
  useSettingsViewModel(rpc: Rpc) {
    return () => useSettingsViewModel(rpc);
  }

  @provides()
  usePreferencesViewModel(rpc: Rpc, webPush: WebPush) {
    return () => usePreferencesViewModel(rpc, webPush);
  }

  @provides()
  useNotificationsViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return (projectId: string) => useNotificationsViewModel(rpc, chatComposer, projectId);
  }

  @provides()
  useRequestPanelViewModel(rpc: Rpc, chatComposer: ChatComposer) {
    return (runId: string) => useRequestPanelViewModel(rpc, chatComposer, runId);
  }
}
