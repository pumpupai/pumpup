/// SHA-256 of `dist/.vite/manifest.json`, injected by the inline plugin in vite.config.ts.
/// `"dev"` when `vite dev` is serving — short-circuits drift detection.
declare const __FE_BUILD_HASH__: string;

/// API semver from frontend/package.json, baked in at build time.
declare const __APP_VERSION__: string;

/// Build number — commits since v<APP_VERSION> tag. From mise `BUILD_NUMBER`.
declare const __BUILD_NUMBER__: string;

/// Short git SHA of HEAD at build time.
declare const __GIT_SHA__: string;

export const FE_BUILD_HASH = __FE_BUILD_HASH__;
export const APP_VERSION = __APP_VERSION__;
export const BUILD_NUMBER = __BUILD_NUMBER__;
export const GIT_SHA = __GIT_SHA__;
