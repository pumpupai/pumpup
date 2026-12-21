import { type ComponentType, lazy } from "react";

/// `React.lazy` over a module's named export — our components have no default exports. A stale chunk resolves to
/// `undefined` while `vite:preloadError` reloads the page, so it renders nothing.
export function lazyNamed<K extends string, P>(load: () => Promise<Record<K, ComponentType<P>> | undefined>, name: K) {
  const reloading: ComponentType<P> = () => null;
  return lazy(async () => ({ default: (await load())?.[name] ?? reloading }));
}
