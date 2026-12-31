import { formatAppName, getAppColor, normalizeAppKey } from "../lib/labels";
import styles from "./SourceBadge.module.css";

export function SourceBadge({
  source,
  className,
}: {
  source: string | null | undefined;
  className?: string;
}) {
  const key = normalizeAppKey(source) || "unknown";
  const label = formatAppName(source);
  const color = getAppColor(source);

  return (
    <span
      className={[styles.appLabel, className].filter(Boolean).join(" ")}
      data-source={key}
    >
      <span
        className={styles.swatch}
        style={{ backgroundColor: color }}
        aria-hidden="true"
      />
      <span>{label}</span>
    </span>
  );
}
