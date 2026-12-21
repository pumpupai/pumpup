import { KnockProvider } from "@knocklabs/react";
import type { ReactNode } from "react";
import type { NotificationTokenResp } from "@/rpc/types";
import { cloudConfig } from "../config";

type Props = { token: NotificationTokenResp | undefined; refresh: () => Promise<string>; children: ReactNode };

/// Knock's provider over a server-minted user token, refreshed in place on expiry. Renders nothing until the token
/// loads.
export function KnockScope(p: Props) {
  if (!p.token) {
    return null;
  }

  return (
    <KnockProvider
      apiKey={cloudConfig.knockPublicKey}
      identificationStrategy="skip"
      onUserTokenExpiring={p.refresh}
      user={{ id: p.token.userId }}
      userToken={p.token.userToken}
    >
      {p.children}
    </KnockProvider>
  );
}
