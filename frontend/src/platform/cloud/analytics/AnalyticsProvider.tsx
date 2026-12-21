import { PostHogErrorBoundary, PostHogProvider } from "posthog-js/react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { PlatformGraph } from "../PlatformGraph";

type Props = DependenciesOf<PlatformGraph, "analyticsService"> & { children: ReactNode };

export const AnalyticsProvider = injectComponent(InternalAnalyticsProvider, PlatformGraph);

function InternalAnalyticsProvider(p: Props) {
  return <PostHogProvider client={p.analyticsService.client}>{p.children}</PostHogProvider>;
}

export function AnalyticsErrorBoundary(p: { fallback: ReactNode; children: ReactNode }) {
  return <PostHogErrorBoundary fallback={p.fallback}>{p.children}</PostHogErrorBoundary>;
}
