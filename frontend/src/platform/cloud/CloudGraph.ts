// biome-ignore-all lint/correctness/useHookAtTopLevel:Obsidian DI pattern — factory returns a hook caller
import { graph, ObjectGraph, provides, singleton } from "react-obsidian";
import { ApplicationGraph, type Rpc } from "@/graphs/ApplicationGraph";
import type { ObjectId } from "@/rpc/runtime";
import { useAppKnockFeedViewModel } from "./knock/AppKnockFeedViewModel";
import { useOrgSlackScopeViewModel } from "./knock/OrgSlackScopeViewModel";
import { useProjectSlackScopeViewModel } from "./knock/ProjectSlackScopeViewModel";
import { useProjectSlackChannelsViewModel } from "./slack/ProjectSlackChannelsViewModel";
import { useSlackConnectionViewModel } from "./slack/SlackConnectionViewModel";

/// Cloud-only Obsidian graph extending `ApplicationGraph` — registers all cloud ViewModels so `ApplicationGraph`
/// stays free of cloud SDKs.
@singleton()
@graph({ subgraphs: [ApplicationGraph] })
export class CloudGraph extends ObjectGraph {
  @provides()
  useAppKnockFeedViewModel(rpc: Rpc) {
    return () => useAppKnockFeedViewModel(rpc);
  }

  @provides()
  useOrgSlackScopeViewModel(rpc: Rpc) {
    return () => useOrgSlackScopeViewModel(rpc);
  }

  @provides()
  useProjectSlackScopeViewModel(rpc: Rpc) {
    return (projectId: ObjectId) => useProjectSlackScopeViewModel(rpc, projectId);
  }

  @provides()
  useSlackConnectionViewModel() {
    return () => useSlackConnectionViewModel();
  }

  @provides()
  useProjectSlackChannelsViewModel() {
    return (projectId: ObjectId) => useProjectSlackChannelsViewModel(projectId);
  }
}
