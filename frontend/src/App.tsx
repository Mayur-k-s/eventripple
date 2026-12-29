import { useState } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { useAuth } from "./auth/AuthContext";
import { AppShell, type ConnectionState } from "./components/AppShell";
import { StatePanel } from "./components/StatePanel";
import { EmitTestEventPage } from "./pages/EmitTestEventPage";
import { FailedEventsPage } from "./pages/FailedEventsPage";
import { HistoryPage } from "./pages/HistoryPage";
import { LiveFeedPage } from "./pages/LiveFeedPage";
import { LoginPage } from "./pages/LoginPage";
import { RegisterPage } from "./pages/RegisterPage";
import { RuleEditorPage } from "./pages/RuleEditorPage";
import { SlackDeliveriesPage } from "./pages/SlackDeliveriesPage";

function AdminOnlyRoute({ children }: { children: React.ReactNode }) {
  const { isAdmin } = useAuth();
  if (!isAdmin) {
    return <StatePanel kind="no-permission" message="Only admins can view this page." />;
  }
  return <>{children}</>;
}

export function App() {
  const { session } = useAuth();
  const [connectionState, setConnectionState] = useState<ConnectionState>("connecting");

  if (!session) {
    return (
      <Routes>
        <Route path="/register" element={<RegisterPage />} />
        <Route path="*" element={<LoginPage />} />
      </Routes>
    );
  }

  return (
    <AppShell>
      <Routes>
        <Route path="/" element={<Navigate to="/live" replace />} />
        <Route path="/login" element={<Navigate to="/live" replace />} />
        <Route path="/register" element={<Navigate to="/live" replace />} />
        <Route
          path="/live"
          element={
            <LiveFeedPage
              connectionState={connectionState}
              onConnectionStateChange={setConnectionState}
            />
          }
        />
        <Route path="/history" element={<HistoryPage />} />
        <Route path="/rules" element={<RuleEditorPage />} />
        <Route
          path="/emit"
          element={
            <AdminOnlyRoute>
              <EmitTestEventPage />
            </AdminOnlyRoute>
          }
        />
        <Route
          path="/failed"
          element={
            <AdminOnlyRoute>
              <FailedEventsPage />
            </AdminOnlyRoute>
          }
        />
        <Route
          path="/deliveries"
          element={
            <AdminOnlyRoute>
              <SlackDeliveriesPage />
            </AdminOnlyRoute>
          }
        />
        <Route path="*" element={<Navigate to="/live" replace />} />
      </Routes>
    </AppShell>
  );
}
