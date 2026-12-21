import { execSync } from "node:child_process";
import { createHash } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import posthogRollupPlugin from "@posthog/rollup-plugin";
import babel from "@rolldown/plugin-babel";
import react from "@vitejs/plugin-react";
import { compression } from "vite-plugin-compression2";
import mkcert from "vite-plugin-mkcert";
//import { defineConfig } from "vite";
import { defineConfig } from "vitest/config";
import pkg from "./package.json" with { type: "json" };

/// FE build identity = sha256 over src/ + package.json + aube-lock.yaml contents (sorted).
/// Changes iff any FE source changes; BE-only deploys leave it untouched.
function hashSrcTree(): string {
  const cmd = "find src package.json aube-lock.yaml -type f | sort | xargs cat | sha256sum";
  return execSync(cmd, { encoding: "utf-8" }).split(" ")[0].slice(0, 16);
}

export default defineConfig(({ command }) => {
  const target = process.env.VITE_TARGET === "oss" ? "oss" : "cloud";
  const isCloud = target === "cloud";
  const buildHash = command === "build" ? hashSrcTree() : "dev";
  const appVersion = pkg.version;
  /// clerk-js loads from Clerk's CDN pinned to the installed version, so an `aube` upgrade moves both.
  /// Skipped on OSS builds so the OSS bundle does not require `@clerk/clerk-js` in node_modules.
  const clerkJsVersion = isCloud
    ? JSON.parse(fs.readFileSync("node_modules/@clerk/clerk-js/package.json", "utf-8")).version
    : "";
  /// SRI for that script: the CDN serves the same bytes as the installed dist file.
  const clerkJsIntegrity = isCloud
    ? createHash("sha384")
        .update(fs.readFileSync("node_modules/@clerk/clerk-js/dist/clerk.browser.js"))
        .digest("base64")
    : "";
  /// `BUILD_NUMBER` + `GIT_SHA` provided by mise (root mise.toml `[vars]`).
  const buildNumber = process.env.BUILD_NUMBER ?? "dev";
  const gitSha = process.env.GIT_SHA ?? "dev";
  /// PostHog sourcemap upload runs only in CI on cloud builds (personal API key present); local `aubr build` is a no-op.
  const posthogSourceMapKey = isCloud ? process.env.POSTHOG_SOURCE_MAP_KEY : undefined;
  /// Dev port + RPC proxy target — slot-offset per worktree via mise (dev/worktree-env.sh).
  const webPort = Number(process.env.PU_WEB_PORT) || 5173;
  const apiTarget = process.env.PU_API_TARGET ?? "http://localhost:8080";

  // Emit `dist/build-version.txt` post-build so the BE can read the same hash from classpath:/static/.
  const emitBuildVersion = {
    name: "emit-build-version",
    apply: "build" as const,
    writeBundle() {
      fs.writeFileSync("dist/build-version.txt", buildHash);
    },
  };

  return {
    base: "/",
    resolve: {
      tsconfigPaths: true,
      alias: {
        "@platform": path.resolve(import.meta.dirname, "src/platform", target),
      },
    },
    define: {
      __APP_TARGET__: JSON.stringify(target),
      __FE_BUILD_HASH__: JSON.stringify(buildHash),
      __APP_VERSION__: JSON.stringify(appVersion),
      __BUILD_NUMBER__: JSON.stringify(buildNumber),
      __GIT_SHA__: JSON.stringify(gitSha),
      __CLERK_JS_VERSION__: JSON.stringify(clerkJsVersion),
      __CLERK_JS_INTEGRITY__: JSON.stringify(clerkJsIntegrity ? `sha384-${clerkJsIntegrity}` : ""),
    },
    // Emit .map files with no `sourceMappingURL` shipped to browsers — uploaded to PostHog, not served.
    build: { sourcemap: "hidden" },
    plugins: [
      // @vitejs/plugin-react v6 dropped the inline `babel` option — it now uses oxc for transforms.
      // Use @rolldown/plugin-babel to apply babel plugins for react-obsidian DI + stage-3 decorators.
      // Must run before plugin-react so decorators are lowered before oxc sees them.
      babel({
        include: /\.(?:[jt]sx?)(?:$|\?)/,
        plugins: [
          "react-obsidian/dist/transformers/babel-plugin-obsidian",
          ["@babel/plugin-proposal-decorators", { version: "2023-11" }],
        ],
      }),
      react(),
      // Set NO_HTTPS=1 to disable mkcert for plain-HTTP dev.
      // `hosts` adds the internal-agents box's magicdns name to the cert SAN (alongside the localhost default).
      !process.env.NO_HTTPS && mkcert({ hosts: ["internal-agents"] }),
      compression({
        algorithms: ["brotliCompress"],
        exclude: [/\.(br)$/, /\.(gz)$/],
        threshold: 4096, // skip tiny files
      }),
      emitBuildVersion,
      // Use the rollup plugin, NOT PostHog's post-build GitHub Action: the chunkId `//#` comment must be
      // in dist/*.js before `build-all` bakes dist/ into the BE image, and an action can't slot mid-task.
      !!posthogSourceMapKey &&
        posthogRollupPlugin({
          personalApiKey: posthogSourceMapKey,
          projectId: process.env.POSTHOG_PROJECT_ID,
          host: "https://numbers.pumpup.com",
          sourcemaps: {
            enabled: true,
            releaseVersion: gitSha,
            deleteAfterUpload: true, // chunkId stays in dist JS; .map removed post-upload (not baked/served)
          },
        }),
    ],
    server: {
      // this ensures that the browser opens upon server start
      //open: true,
      port: webPort,
      // Bind loopback + tailscale0 so the internal-agents box is reachable as https://internal-agents:<port>
      // from a tailnet device while localhost still serves on-box use-cases.
      host: true,
      // vite's DNS-rebind guard blocks unknown Host headers; allow the magicdns name (localhost/IPs always pass),
      // and a developer's ngrok dev domain pointed here for testing on a phone.
      allowedHosts: ["internal-agents", ".ngrok-free.dev"],
      proxy: {
        // Backend serves /rpc/* over plain HTTP in dev (TLS is terminated upstream in prod).
        // `xfwd: true` forwards X-Forwarded-Host/Proto/For so Spring (with
        // `server.forward-headers-strategy: native`) reconstructs the original URL.
        // That makes the request look same-origin to Spring's CORS filter — exact
        // same code path as a prod LB hop, no allow-list needed for dev.
        "/rpc": { target: apiTarget, changeOrigin: true, xfwd: true },
        // SPA REST surface (upload resolution) — same backend, outside the RPC framework.
        "/rest": { target: apiTarget, changeOrigin: true, xfwd: true },
        // Public pages for people outside the org (form links) — server-rendered by the backend.
        "/public": { target: apiTarget, changeOrigin: true, xfwd: true },
      },
      // host: "127.0.0.1", // force ipv4
      strictPort: true,

      // Forward browser runtime errors + console output to the dev-server terminal.
      forwardConsole: {
        unhandledErrors: true,
        logLevels: ["error", "warn", "info", "log", "debug"],
      },

      // https: {
      //   key: fs.readFileSync("./vitedev.key"),
      //   cert: fs.readFileSync("./vitedev.crt"),
      // },
    },
    test: {
      globals: true,
      environment: "jsdom",
      setupFiles: "./vitest.setup.mjs",
    },
  };
});
