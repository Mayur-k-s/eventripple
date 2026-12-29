import { Briefcase, CreditCard, Layers, LifeBuoy, type LucideIcon } from "lucide-react";
import { ICON_STROKE } from "./Icon";
import styles from "./SourceBadge.module.css";

export type SourceTone = "billing" | "crm" | "support" | "neutral";

const SOURCE_META: Record<Exclude<SourceTone, "neutral">, { icon: LucideIcon; className: string }> = {
  billing: { icon: CreditCard, className: styles.billing },
  crm: { icon: Briefcase, className: styles.crm },
  support: { icon: LifeBuoy, className: styles.support },
};

export function getSourceTone(source: string | null | undefined): SourceTone {
  const key = source?.trim().toLowerCase() ?? "";
  if (key === "billing" || key === "crm" || key === "support") {
    return key;
  }
  return "neutral";
}

export function SourceBadge({
  source,
  className,
}: {
  source: string | null | undefined;
  className?: string;
}) {
  const label = source?.trim() || "unknown";
  const tone = getSourceTone(source);
  const meta = tone === "neutral" ? { icon: Layers, className: styles.neutral } : SOURCE_META[tone];
  const Icon = meta.icon;

  return (
    <span
      className={[styles.badge, meta.className, className].filter(Boolean).join(" ")}
      data-source-tone={tone}
      title={label}
    >
      <Icon size={13} strokeWidth={ICON_STROKE} aria-hidden="true" />
      <span className={styles.label}>{label}</span>
    </span>
  );
}
