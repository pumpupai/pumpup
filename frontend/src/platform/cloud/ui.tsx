import { OrganizationProfile, UserProfile } from "@clerk/react";
import type { ReactNode } from "react";
import type { PlatformUI } from "@/platform/types";
import { AnalyticsErrorBoundary, AnalyticsProvider } from "./analytics/AnalyticsProvider";
import { AuthProvider } from "./auth/AuthProvider";
import { settingsClerkAppearance } from "./clerkAppearance";
import { AppFeed } from "./notifications/AppFeed";
import { ProjectSlackSection } from "./slack/ProjectSlackSection";
import { SlackScreen } from "./slack/SlackScreen";

/// Cloud-only settings panes keyed by section base path.
const CLOUD_SETTINGS_PANES: Record<string, ReactNode> = {
  "/account": <UserProfile appearance={settingsClerkAppearance} path="/settings/account" routing="path" />,
  "/organization": (
    <OrganizationProfile appearance={settingsClerkAppearance} path="/settings/organization" routing="path" />
  ),
  "/slack": <SlackScreen />,
};

/// Cloud implementation of the React UI platform boundary.
export const platformUI: PlatformUI = {
  AuthProvider,
  AnalyticsProvider,
  AnalyticsErrorBoundary,
  AppFeed,
  ProjectSlackSection,
  cloudSettingsPanes: CLOUD_SETTINGS_PANES,
};
