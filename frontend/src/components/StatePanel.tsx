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
            <div className={`${styles.bar} ${styles.barEvent}`} />
            <div className={`${styles.bar} ${styles.barSource}`} />
          </div>
        ))}
      </div>
    );
  }

  const label =
    kind === "error"
      ? "Error"
      : kind === "no-permission"
        ? "Access restricted"
        : "No results";

  const defaultMessage =
    kind === "empty"
      ? "No events yet."
      : kind === "error"
        ? "Can't load events right now."
        : "Only admins can view this page.";

  return (
    <div
      className={[styles.panel, kind === "error" ? styles.errorPanel : ""].filter(Boolean).join(" ")}
      role={kind === "error" ? "alert" : "status"}
    >
      <span
        className={[styles.stateLabel, kind === "error" ? styles.errorLabel : ""]
          .filter(Boolean)
          .join(" ")}
      >
        {label}
      </span>
      <p className={styles.message}>{message ?? defaultMessage}</p>
      {actionLabel && onAction ? (
        <Button variant="secondary" onClick={onAction}>
          {actionLabel}
        </Button>
      ) : null}
    </div>
  );
}
