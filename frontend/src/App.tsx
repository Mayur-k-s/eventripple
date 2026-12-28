import { useState } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { useAuth } from "./auth/AuthContext";
import { AppShell, type ConnectionState } from "./components/AppShell";
import { StatePanel } from "./components/StatePanel";
import { LiveFeedPage } from "./pages/LiveFeedPage";
import { PlaceholderPage } from "./pages/PlaceholderPage";
import { TokenGatePage } from "./pages/TokenGatePage";

function AdminOnlyRoute({ children }: { children: React.ReactNode }) {
  const { isAdmin } = useAuth();
  if (!isAdmin) {
    return <StatePanel kind="no-permission" message="Only admins can view this page." />;
  }
  return <>{children}</>;
}

export function App() {
  const { session, isAdmin } = useAuth();
  const [connectionState, setConnectionState] = useState<ConnectionState>("connecting");

  if (!session) {
    return <TokenGatePage />;
  }

  return (
    <AppShell connectionState={connectionState}>
      <Routes>
        <Route path="/" element={<Navigate to="/live" replace />} />
        <Route
          path="/live"
          element={
            <LiveFeedPage
              connectionState={connectionState}
              onConnectionStateChange={setConnectionState}
            />
          }
        />
        <Route
          path="/history"
          element={
            <PlaceholderPage
              title="History"
              description="Filterable event history will be built in the next step."
            />
          }
        />
        <Route
          path="/rules"
          element={
            <PlaceholderPage
              title="Rule editor"
              description={
                isAdmin
                  ? "Rule editing and preview will be built in a later step."
                  : "Only admins can change rules. Read-only view will be built in a later step."
              }
            />
          }
        />
        <Route
          path="/emit"
          element={
            <AdminOnlyRoute>
              <PlaceholderPage
                title="Emit test event"
                description="Test event submission will be built in a later step."
              />
            </AdminOnlyRoute>
          }
        />
        <Route
          path="/failed"
          element={
            <AdminOnlyRoute>
              <PlaceholderPage
                title="Failed events"
                description="Failed events and replay will be built in a later step."
              />
            </AdminOnlyRoute>
          }
        />
        <Route
          path="/deliveries"
          element={
            <AdminOnlyRoute>
              <PlaceholderPage
                title="Slack deliveries"
                description="Delivery tracking will be built in a later step."
              />
            </AdminOnlyRoute>
          }
        />
        <Route path="*" element={<Navigate to="/live" replace />} />
      </Routes>
    </AppShell>
  );
}
