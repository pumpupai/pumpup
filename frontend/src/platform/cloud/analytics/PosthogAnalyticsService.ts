import posthogJs, { type LogAttributes, type PostHog } from "posthog-js";
import * as R from "remeda";
import { config } from "@/infra/config";
import type { AnalyticsService, LogLevel, PublicConfig } from "@/platform/types";
import type { Info } from "@/rpc/types";
import { cloudConfig } from "../config";

/// Cloud analytics and remote logger backed by PostHog.
export class PosthogAnalyticsService implements AnalyticsService {
  readonly client: PostHog;

  constructor() {
    this.client = posthogJs.init(cloudConfig.posthogApiKey, {
      api_host: "https://numbers.pumpup.com",
      defaults: "2026-01-30",
      opt_out_capturing_by_default: config.enableDebug,
      // Autocapture unhandled errors + rejections as `$exception` events (wraps window.onerror).
      capture_exceptions: true,
    });
  }

  /// PostHog is initialized eagerly in the constructor so startup errors are captured.
  init(_cfg: PublicConfig): void {}

  /// Attributes errors/events to the internal user id + tenant — unifies FE & BE on one PostHog person.
  identify(sysInfo: Info, pwaInstalled: boolean): void {
    // group first, so identify's $set never carries a company stored from an earlier login
    this.client.group("company", sysInfo.tenantId);
    // pwa_installed is sent only from the installed app, never false: once true it stays true on every device
    this.client.identify(sysInfo.userId, {
      email: sysInfo.email,
      name: sysInfo.name,
      ...(pwaInstalled && { pwa_installed: true }),
    });
  }

  capture(event: string, props?: Record<string, unknown>): void {
    this.client.capture(event, props);
  }

  captureException(error: unknown, props?: Record<string, unknown>): void {
    this.client.captureException(error, props);
  }

  /// Forwards a log line to PostHog's logger on deployed (non-debug) builds.
  log(level: LogLevel, message: string, rest: unknown[]): void {
    if (!config.enableDebug) {
      this.client.logger[level](message, attrs(rest));
    }
  }

  reset(): void {
    this.client.reset();
  }
}

/// Fold a console-style variadic tail into PostHog attributes: a lone context object passes through,
/// anything else nests under `args`.
function attrs(rest: unknown[]): LogAttributes | undefined {
  if (rest.length === 1 && R.isPlainObject(rest[0])) {
    return rest[0] as LogAttributes;
  }
  return rest.length > 0 ? { args: rest } : undefined;
}
