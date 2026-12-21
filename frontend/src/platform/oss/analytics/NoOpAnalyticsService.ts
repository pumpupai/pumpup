import type { AnalyticsService, LogLevel, PublicConfig } from "@/platform/types";
import type { Info } from "@/rpc/types";

/// No-op analytics service for OSS builds (zero telemetry).
export class NoOpAnalyticsService implements AnalyticsService {
  init(_cfg: PublicConfig): void {}
  identify(_sysInfo: Info, _pwaInstalled: boolean): void {}
  capture(_event: string, _props?: Record<string, unknown>): void {}
  captureException(_error: unknown, _props?: Record<string, unknown>): void {}
  log(_level: LogLevel, _message: string, _rest: unknown[]): void {}
  reset(): void {}
}
