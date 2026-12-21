import type { PlatformUI } from "@/platform/types";
import { AnalyticsErrorBoundary, AnalyticsProvider } from "./analytics/AnalyticsProvider";
import { AuthProvider } from "./auth/AuthProvider";
import { AppFeed, ProjectSlackSection } from "./notifications/AppFeed";

/// OSS implementation of the React UI platform boundary.
export const platformUI: PlatformUI = {
  AuthProvider,
  AnalyticsProvider,
  AnalyticsErrorBoundary,
  AppFeed,
  ProjectSlackSection,
  cloudSettingsPanes: {},
};
