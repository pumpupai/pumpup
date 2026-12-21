import { KnockSlackProvider } from "@knocklabs/react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { backendConfig } from "@/infra/backend";
import type { ObjectId } from "@/rpc/runtime";
import type { NotificationTokenResp } from "@/rpc/types";
import { CloudGraph } from "../CloudGraph";
import { cloudConfig } from "../config";
import { KnockScope } from "./KnockScope";

type OrgProps = DependenciesOf<CloudGraph, "useOrgSlackScopeViewModel"> & { children: ReactNode };

export const OrgSlackScope = injectComponent(InternalOrgSlackScope, CloudGraph);

/// SlackKit for the org's Slack settings — the admin-only token (system.slackToken) to connect or disconnect
/// the workspace. Renders nothing until the token loads.
function InternalOrgSlackScope(p: OrgProps) {
  const vm = p.useOrgSlackScopeViewModel();
  return (
    <KnockSlackScope refresh={vm.refresh} token={vm.token}>
      {p.children}
    </KnockSlackScope>
  );
}

type ProjectProps = DependenciesOf<CloudGraph, "useProjectSlackScopeViewModel"> & {
  projectId: ObjectId;
  children: ReactNode;
};

export const ProjectSlackScope = injectComponent(InternalProjectSlackScope, CloudGraph);

/// SlackKit for one project's channel picks — the owner-gated token (projects.slackToken). Renders nothing until the token
/// loads.
function InternalProjectSlackScope(p: ProjectProps) {
  const vm = p.useProjectSlackScopeViewModel(p.projectId);
  return (
    <KnockSlackScope refresh={vm.refresh} token={vm.token}>
      {p.children}
    </KnockSlackScope>
  );
}

type Props = { token: NotificationTokenResp | undefined; refresh: () => Promise<string>; children: ReactNode };

/// SlackKit over a Slack token — the org's workspace connection is the tenant's.
function KnockSlackScope(p: Props) {
  return (
    <KnockScope refresh={p.refresh} token={p.token}>
      <KnockSlackProvider
        knockSlackChannelId={cloudConfig.knockSlackChannelId}
        tenantId={backendConfig.systemInfo.tenantId}
      >
        {p.children}
      </KnockSlackProvider>
    </KnockScope>
  );
}
