import { graph, ObjectGraph, provides, singleton } from "react-obsidian";
import { PosthogAnalyticsService } from "./analytics/PosthogAnalyticsService";
import { ClerkAuthService } from "./auth/ClerkAuthService";
import { FcmWebPush } from "./notifications/FcmWebPush";

/// Cloud platform subgraph — supplies Clerk, PostHog, and FCM implementations to `ApplicationGraph`.
@singleton()
@graph()
export class PlatformGraph extends ObjectGraph {
  @provides()
  @singleton()
  authService(): ClerkAuthService {
    return new ClerkAuthService();
  }

  @provides()
  @singleton()
  analyticsService(): PosthogAnalyticsService {
    return new PosthogAnalyticsService();
  }

  @provides()
  @singleton()
  webPush(): FcmWebPush {
    return new FcmWebPush();
  }
}
