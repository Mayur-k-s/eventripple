import { useEffect, useState, type ReactNode } from "react";
import { NavLink } from "react-router-dom";
import {
  Activity,
  AlertTriangle,
  Bell,
  Clock,
  FileCode2,
  LogOut,
  Menu,
  Send,
  X,
} from "lucide-react";
import { useAuth } from "../auth/AuthContext";
import styles from "./AppShell.module.css";

interface NavItem {
  to: string;
  label: string;
  icon: typeof Activity;
  adminOnly?: boolean;
}

const NAV_ITEMS: NavItem[] = [
  { to: "/live", label: "Live feed", icon: Activity },
  { to: "/history", label: "History", icon: Clock },
  { to: "/rules", label: "Rule editor", icon: FileCode2 },
  { to: "/emit", label: "Emit test event", icon: Send, adminOnly: true },
  { to: "/failed", label: "Failed events", icon: AlertTriangle, adminOnly: true },
  { to: "/deliveries", label: "Slack deliveries", icon: Bell, adminOnly: true },
];

export type ConnectionState = "connecting" | "live" | "disconnected";

export interface AppShellProps {
  connectionState: ConnectionState;
  children: ReactNode;
}

export function AppShell({ connectionState, children }: AppShellProps) {
  const { session, isAdmin, signOut } = useAuth();
  const [drawerOpen, setDrawerOpen] = useState(false);

  const visibleItems = NAV_ITEMS.filter((item) => !item.adminOnly || isAdmin);
  const statusLabel =
    connectionState === "live"
      ? "Live"
      : connectionState === "connecting"
        ? "Connecting"
        : "Disconnected";
  const isDisconnected = connectionState === "disconnected";

  useEffect(() => {
    if (!drawerOpen) {
      return;
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        setDrawerOpen(false);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [drawerOpen]);

  return (
    <div className={styles.shell}>
      <header className={styles.topBar}>
        <button
          type="button"
          className={styles.menuButton}
          aria-label="Open menu"
          aria-expanded={drawerOpen}
          aria-controls="main-nav-drawer"
          onClick={() => setDrawerOpen(true)}
        >
          <Menu size={20} strokeWidth={1.75} aria-hidden="true" />
        </button>
        <span className={styles.brand}>EventRipple</span>
        <span
          className={[
            styles.topBarStatus,
            isDisconnected ? styles.topBarStatusDisconnected : "",
          ]
            .filter(Boolean)
            .join(" ")}
        >
          {statusLabel}
        </span>
      </header>

      <button
        type="button"
        className={[styles.backdrop, drawerOpen ? styles.backdropOpen : ""].filter(Boolean).join(" ")}
        aria-label="Close menu"
        tabIndex={drawerOpen ? 0 : -1}
        onClick={() => setDrawerOpen(false)}
      />

      <aside
        id="main-nav-drawer"
        className={[styles.rail, drawerOpen ? styles.railOpen : ""].filter(Boolean).join(" ")}
        aria-label="Primary navigation"
      >
        <div className={styles.brandRow}>
          <span className={styles.brand}>EventRipple</span>
          <button
            type="button"
            className={styles.closeButton}
            aria-label="Close menu"
            onClick={() => setDrawerOpen(false)}
          >
            <X size={20} strokeWidth={1.75} aria-hidden="true" />
          </button>
        </div>

        <nav className={styles.nav} aria-label="Main">
          {visibleItems.map((item) => {
            const Icon = item.icon;
            return (
              <NavLink
                key={item.to}
                to={item.to}
                className={({ isActive }) =>
                  [styles.navLink, isActive ? styles.navLinkActive : ""].filter(Boolean).join(" ")
                }
                onClick={() => setDrawerOpen(false)}
              >
                <Icon size={17} strokeWidth={1.75} aria-hidden="true" />
                <span>{item.label}</span>
              </NavLink>
            );
          })}
        </nav>

        <div className={styles.railFooter}>
          <span
            className={[
              styles.statusText,
              isDisconnected ? styles.statusDisconnected : "",
            ]
              .filter(Boolean)
              .join(" ")}
          >
            {statusLabel}
          </span>
          {session ? (
            <div className={styles.userRow}>
              <span className={styles.userName}>{session.subject}</span>
              <span className={styles.userRole}>{isAdmin ? "Admin" : "Member"}</span>
            </div>
          ) : null}
          <button
            type="button"
            className={styles.signOutButton}
            onClick={() => {
              setDrawerOpen(false);
              signOut();
            }}
          >
            <LogOut size={16} strokeWidth={1.75} aria-hidden="true" />
            <span>Sign out</span>
          </button>
        </div>
      </aside>

      <main className={styles.main}>
        <div className={styles.mainInner}>{children}</div>
      </main>
    </div>
  );
}
