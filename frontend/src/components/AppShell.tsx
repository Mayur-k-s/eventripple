import { useEffect, useState, type ReactNode } from "react";
import { NavLink } from "react-router-dom";
import { Menu, X } from "lucide-react";
import { useAuth } from "../auth/AuthContext";
import { ICON_STROKE } from "./Icon";
import styles from "./AppShell.module.css";

interface NavItem {
  to: string;
  label: string;
  adminOnly?: boolean;
}

const NAV_ITEMS: NavItem[] = [
  { to: "/live", label: "Live feed" },
  { to: "/history", label: "History" },
  { to: "/rules", label: "Feed wording" },
  { to: "/emit", label: "Send a test", adminOnly: true },
  { to: "/failed", label: "Failed events", adminOnly: true },
  { to: "/deliveries", label: "Slack deliveries", adminOnly: true },
];

export type ConnectionState = "connecting" | "live" | "disconnected";

export interface AppShellProps {
  children: ReactNode;
}

export function RippleMark({ size = 24 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      aria-hidden="true"
      className={styles.brandMark}
    >
      <circle cx="12" cy="12" r="2.5" />
      <circle cx="12" cy="12" r="7" opacity="0.6" />
      <circle cx="12" cy="12" r="11" opacity="0.25" />
    </svg>
  );
}

export function AppShell({ children }: AppShellProps) {
  const { session, isAdmin, signOut } = useAuth();
  const [drawerOpen, setDrawerOpen] = useState(false);

  const visibleItems = NAV_ITEMS.filter((item) => !item.adminOnly || isAdmin);
  const userName = session?.displayName ?? session?.subject ?? "";
  const userRole = isAdmin ? "admin" : "member";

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
        <div className={styles.topBarInner}>
          <button
            type="button"
            className={styles.menuButton}
            aria-label="Open menu"
            aria-expanded={drawerOpen}
            aria-controls="main-nav-drawer"
            onClick={() => setDrawerOpen(true)}
          >
            <Menu size={20} strokeWidth={ICON_STROKE} aria-hidden="true" />
          </button>

          <NavLink to="/live" className={styles.brand}>
            <RippleMark size={24} />
            <span>EventRipple</span>
          </NavLink>

          <nav className={styles.desktopNav} aria-label="Main">
            {visibleItems.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                className={({ isActive }) =>
                  [styles.navLink, isActive ? styles.navLinkActive : ""].filter(Boolean).join(" ")
                }
              >
                {item.label}
              </NavLink>
            ))}
          </nav>

          <div className={styles.accountArea}>
            {session ? (
              <span className={styles.userSummary}>
                {userName}, {userRole}
              </span>
            ) : null}
            <button
              type="button"
              className={styles.signOutLink}
              onClick={() => {
                setDrawerOpen(false);
                signOut();
              }}
            >
              Sign out
            </button>
          </div>
        </div>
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
        className={[styles.drawer, drawerOpen ? styles.drawerOpen : ""].filter(Boolean).join(" ")}
        aria-label="Mobile navigation"
      >
        <div className={styles.drawerHeader}>
          <span className={styles.brand}>
            <RippleMark size={22} />
            <span>EventRipple</span>
          </span>
          <button
            type="button"
            className={styles.closeButton}
            aria-label="Close menu"
            onClick={() => setDrawerOpen(false)}
          >
            <X size={20} strokeWidth={ICON_STROKE} aria-hidden="true" />
          </button>
        </div>

        <nav className={styles.drawerNav} aria-label="Drawer navigation">
          {visibleItems.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              className={({ isActive }) =>
                [styles.drawerLink, isActive ? styles.drawerLinkActive : ""]
                  .filter(Boolean)
                  .join(" ")
              }
              onClick={() => setDrawerOpen(false)}
            >
              {item.label}
            </NavLink>
          ))}
        </nav>

        <div className={styles.drawerFooter}>
          {session ? (
            <span className={styles.drawerUser}>
              {userName}, {userRole}
            </span>
          ) : null}
          <button
            type="button"
            className={styles.drawerSignOut}
            onClick={() => {
              setDrawerOpen(false);
              signOut();
            }}
          >
            Sign out
          </button>
        </div>
      </aside>

      <main className={styles.main}>{children}</main>
    </div>
  );
}
