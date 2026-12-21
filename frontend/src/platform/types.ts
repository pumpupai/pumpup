import type { ComponentType, ReactNode } from "react";
import type { Observable } from "react-obsidian";
import type { Rpc } from "@/graphs/ApplicationGraph";
import type { Info, ProjectDetail } from "@/rpc/types";

/// Shared platform contracts implemented by `src/platform/cloud/*` and `src/platform/oss/*`.

export type PublicFeatures = {
  billing: boolean;
  notifications: boolean;
  push: boolean;
};

export type PublicConfig = {
  target: "cloud" | "oss";
  features: PublicFeatures;
};

/// Display-ready view of the signed-in user for headers, menus, and greetings.
export type CurrentUser = {
  displayName: string;
  firstName: string | null;
  email: string;
  initial: string;
  imageUrl: string;
};

/// This browser's push: on (registered), off, or blocked in site settings.
export type PushState = "on" | "off" | "denied";

/// This browser's push for display: why it can't have push, else whether it's on.
export type PushStatus = PushState | "needsInstall" | "unsupported";

export type PushHookState = {
  status: PushStatus;
  installed: boolean;
  busy: boolean;
  enable: () => void | Promise<void>;
  disable: () => void | Promise<void>;
};

/// One agent note item in the Inbox Notifications tab.
export type InboxNoteItem = {
  id: string;
  title: string;
  body: string;
  path: string;
  insertedAt: string;
  read: boolean;
};

/// State and actions for the Inbox Notifications tab.
export type InboxFeedState = {
  items: InboxNoteItem[];
  loading: boolean;
  unreadCount: number;
  markAsRead: (id: string) => void;
  markAsArchived: (id: string) => void;
  archiveAll: () => void;
};

/// The app-wide billing banner: title, body, admin CTA label, and Control Plane billing URL.
export type BillingBanner = {
  title: string;
  body: string;
  cta: string | null;
  portalUrl: string | null;
};

export type LogLevel = "info" | "warn" | "error" | "debug";

/// Stateless auth service contract (provided by `PlatformGraph`).
export type AuthService = {
  readonly orgMembersSettingsPath: string | null;
  init(cfg: PublicConfig): Promise<void>;
  getAccessToken(): Promise<string>;
  redirectToSignIn(): void;
  signedInEmail(): string | undefined;
};

/// Stateless analytics and remote logging contract (provided by `PlatformGraph`).
export type AnalyticsService = {
  init(cfg: PublicConfig): void;
  identify(sysInfo: Info, pwaInstalled: boolean): void;
  capture(event: string, props?: Record<string, unknown>): void;
  captureException(error: unknown, props?: Record<string, unknown>): void;
  log(level: LogLevel, message: string, rest: unknown[]): void;
  reset(): void;
};

/// Stateful browser push model contract (provided by `PlatformGraph`).
export type WebPush = {
  readonly state: Observable<PushState>;
};

/// React UI boundary: providers and platform-specific view components. Views only — never import from ViewModels.
export type PlatformUI = {
  AuthProvider: ComponentType<{ children: ReactNode }>;
  AnalyticsProvider: ComponentType<{ children: ReactNode }>;
  AnalyticsErrorBoundary: ComponentType<{ fallback: ReactNode; children: ReactNode }>;
  AppFeed: ComponentType<{ projectId: string | null; children: ReactNode }>;
  ProjectSlackSection: ComponentType<{ project: ProjectDetail }>;
  cloudSettingsPanes: Record<string, ReactNode>;
};

/// Non-view platform hooks and static feature flags safe to import from ViewModels and `ApplicationGraph`.
export type PlatformHooks = {
  useCurrentUser: () => CurrentUser | null;
  useIsAdmin: () => boolean;
  useSignOut: () => () => Promise<void>;
  usePush: (webPush: WebPush) => PushHookState;
  usePushSignOut: (webPush: WebPush) => () => Promise<void>;
  useUnreadNotificationsCount: () => number;
  useInboxNotifications: () => InboxFeedState;
  useBillingGate: (rpc: Rpc) => BillingBanner | null;
  billingEnabled: boolean;
  notificationsEnabled: boolean;
  defaultSettingsPath: string;
  cloudSettingsPaths: ReadonlySet<string>;
};
