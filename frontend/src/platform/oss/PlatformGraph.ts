import { graph, ObjectGraph, provides, singleton } from "react-obsidian";
import { NoOpAnalyticsService } from "./analytics/NoOpAnalyticsService";
import { PasswordAuthService } from "./auth/PasswordAuthService";
import { NoOpWebPush } from "./notifications/NoOpWebPush";

/// OSS platform subgraph — supplies password auth and no-op implementations to `ApplicationGraph`.
@singleton()
@graph()
export class PlatformGraph extends ObjectGraph {
  @provides()
  @singleton()
  authService(): PasswordAuthService {
    return new PasswordAuthService();
  }

  @provides()
  @singleton()
  analyticsService(): NoOpAnalyticsService {
    return new NoOpAnalyticsService();
  }

  @provides()
  @singleton()
  webPush(): NoOpWebPush {
    return new NoOpWebPush();
  }
}
