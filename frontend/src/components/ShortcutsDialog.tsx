import { useEffect, useRef } from "react";
import { X } from "lucide-react";
import { ICON_STROKE } from "./Icon";
import styles from "./ShortcutsDialog.module.css";

const SHORTCUTS: ReadonlyArray<{ key: string; label: string }> = [
  { key: "j", label: "Select next event" },
  { key: "k", label: "Select previous event" },
  { key: "Enter", label: "Open event details" },
  { key: "r", label: "Show new events or refresh when disconnected" },
  { key: "/", label: "Jump to History filters" },
  { key: "?", label: "Toggle this shortcuts help" },
  { key: "Esc", label: "Close panel or clear selection" },
];

export function ShortcutsDialog({ onClose }: { onClose: () => void }) {
  const closeRef = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    closeRef.current?.focus();
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        event.preventDefault();
        onClose();
      }
    }
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [onClose]);

  return (
    <div
      className={styles.backdrop}
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          onClose();
        }
      }}
    >
      <div
        className={styles.dialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby="shortcuts-dialog-title"
      >
        <header className={styles.header}>
          <h2 id="shortcuts-dialog-title" className={styles.title}>
            Keyboard shortcuts
          </h2>
          <button
            ref={closeRef}
            type="button"
            className={styles.closeButton}
            aria-label="Close shortcuts help"
            onClick={onClose}
          >
            <X size={20} strokeWidth={ICON_STROKE} aria-hidden="true" />
          </button>
        </header>
        <dl className={styles.list}>
          {SHORTCUTS.map((entry) => (
            <div key={entry.key} style={{ display: "contents" }}>
              <dt>
                <kbd className={styles.key}>{entry.key}</kbd>
              </dt>
              <dd>{entry.label}</dd>
            </div>
          ))}
        </dl>
      </div>
    </div>
  );
}
