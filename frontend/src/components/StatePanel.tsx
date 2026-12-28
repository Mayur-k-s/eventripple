import { AlertCircle, Lock } from "lucide-react";
import { Button } from "./Button";
import styles from "./StatePanel.module.css";

export type StatePanelKind = "loading" | "empty" | "error" | "no-permission";

export interface StatePanelProps {
  kind: StatePanelKind;
  message?: string;
  actionLabel?: string;
  onAction?: () => void;
  rows?: number;
}

export function StatePanel({
  kind,
  message,
  actionLabel,
  onAction,
  rows = 5,
}: StatePanelProps) {
  if (kind === "loading") {
    return (
      <div className={styles.loadingList} role="status" aria-live="polite" aria-label="Loading events">
        <span className="sr-only">{message ?? "Loading events"}</span>
        {Array.from({ length: rows }).map((_, index) => (
          <div key={index} className={styles.loadingRow} aria-hidden="true">
            <div className={`${styles.bar} ${styles.barTime}`} />
            <div className={styles.barStack}>
              <div className={`${styles.bar} ${styles.barWide}`} />
              <div className={`${styles.bar} ${styles.barNarrow}`} />
            </div>
          </div>
        ))}
      </div>
    );
  }

  const defaultMessage =
    kind === "empty"
      ? "No events yet."
      : kind === "error"
        ? "Can't load events right now."
        : "Only admins can view this page.";

  return (
    <div className={styles.panel} role={kind === "error" ? "alert" : "status"}>
      <div className={styles.rowHeader}>
        {kind === "error" ? (
          <AlertCircle className={styles.errorIcon} size={18} strokeWidth={1.75} aria-hidden="true" />
        ) : kind === "no-permission" ? (
          <Lock className={styles.mutedIcon} size={18} strokeWidth={1.75} aria-hidden="true" />
        ) : null}
        <p className={styles.message}>{message ?? defaultMessage}</p>
      </div>
      {actionLabel && onAction ? (
        <Button variant="secondary" onClick={onAction}>
          {actionLabel}
        </Button>
      ) : null}
    </div>
  );
}
