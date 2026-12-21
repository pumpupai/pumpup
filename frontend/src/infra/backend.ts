/** Backend handlers for semi-static logic retreived from the BE on startup */

import type { Info } from "@/rpc/types.ts";
import { log } from "./index";

type SystemInfo = Info;

type UserInfo = {
  id: string;
  email: string;
  name: string;
};

// stores/serverConfig.ts
// interface ServerConfig {
//   featureFlags: Record<string, boolean>;
//   maintenanceMode: boolean;
//   minAppVersion: string;
//   // etc
// }

class BackendConfig {
  private _systemInfo!: SystemInfo;
  private _userInfo!: UserInfo;

  set systemInfo(systemInfo: SystemInfo) {
    log.log("Setting system info", { systemInfo: systemInfo });
    this._systemInfo = systemInfo;
  }

  get systemInfo(): SystemInfo {
    if (!this._systemInfo) {
      throw new Error("SystemInfo not initialized");
    }
    return this._systemInfo;
  }

  set userInfo(userInfo: UserInfo) {
    log.log("Setting user info", { userInfo: userInfo });
    this._userInfo = userInfo;
  }

  get userInfo(): UserInfo {
    if (!this._userInfo) {
      throw new Error("UserInfo not initialized");
    }
    return this._userInfo;
  }

  // Convenience getters
  // get featureFlags() { return this.get().featureFlags; }
  // isFeatureEnabled(flag: string) { return this.featureFlags[flag] ?? false; }
}

export const backendConfig = new BackendConfig();
