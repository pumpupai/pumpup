import { Component, type ErrorInfo, type ReactNode } from "react";

export function AnalyticsProvider(p: { children: ReactNode }) {
  return <>{p.children}</>;
}

type BoundaryProps = { fallback: ReactNode; children: ReactNode };
type BoundaryState = { hasError: boolean };

/// Standard React ErrorBoundary on OSS builds.
export class AnalyticsErrorBoundary extends Component<BoundaryProps, BoundaryState> {
  state: BoundaryState = { hasError: false };

  static getDerivedStateFromError(): BoundaryState {
    return { hasError: true };
  }

  override componentDidCatch(_error: Error, _info: ErrorInfo) {}

  override render() {
    return this.state.hasError ? this.props.fallback : this.props.children;
  }
}
