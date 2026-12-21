import "@fontsource-variable/inter";
import "@mantine/core/styles.css";
import "@mantine/dates/styles.css";
import "@mantine/notifications/styles.css";
import "mantine-datatable/styles.css";
import "./lightTheme.css";

import { MantineProvider, useMatches } from "@mantine/core";
import { ModalsProvider } from "@mantine/modals";
import { Notifications, type NotificationsProps } from "@mantine/notifications";
import { platformUI } from "@platform/ui";
import { QueryClientProvider } from "@tanstack/react-query";
import { ReactQueryDevtools } from "@tanstack/react-query-devtools";
import { useEffect } from "react";
import { Route, Switch } from "wouter";
import { log, queryClient } from "@/infra";
import { routes } from "@/routes";
import { ErrorFallback } from "@/ui/common/components/ErrorFallback";
import { ConnectDoneScreen } from "@/ui/screens/connect/ConnectDoneScreen";
import { AppShell } from "@/ui/shell/AppShell";
import { Router } from "./Router";
import { cssVariablesResolver, theme } from "./theme";

const { AnalyticsErrorBoundary, AnalyticsProvider, AuthProvider } = platformUI;

export function App() {
  // Debug: Track AppSetup mount/unmount
  useEffect(() => {
    log.log("AppSetup mounted");
    return () => log.log("AppSetup unmounted");
  }, []);

  return (
    <AuthProvider>
      <MantineProvider cssVariablesResolver={cssVariablesResolver} theme={theme}>
        <Toasts />
        <QueryClientProvider client={queryClient}>
          <AnalyticsProvider>
            <AnalyticsErrorBoundary fallback={<ErrorFallback />}>
              <Switch>
                <Route path={routes.connectDone}>{() => <ConnectDoneScreen />}</Route>
                <Route>
                  <ModalsProvider>
                    <AppShell>
                      <Router />
                    </AppShell>
                  </ModalsProvider>
                </Route>
              </Switch>
            </AnalyticsErrorBoundary>
          </AnalyticsProvider>
          {import.meta.env.DEV && <ReactQueryDevtools buttonPosition="bottom-left" />}
        </QueryClientProvider>
      </MantineProvider>
    </AuthProvider>
  );
}

/// The toasts — top centre on a phone, so they don't cover the bottom bar; top right elsewhere.
function Toasts() {
  const position = useMatches<NotificationsProps["position"]>({ base: "top-center", sm: "top-right" });
  return <Notifications position={position} />;
}
