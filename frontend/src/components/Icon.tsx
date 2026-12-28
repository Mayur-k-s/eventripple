import {
  AlertTriangle,
  Building2,
  CheckCircle2,
  CircleDot,
  CreditCard,
  DollarSign,
  FileText,
  Kanban,
  Mail,
  MessageSquare,
  Receipt,
  RefreshCw,
  Ticket,
  Trophy,
  UserPlus,
  type LucideIcon,
} from "lucide-react";

export const ICON_SIZE = 16;
export const ICON_STROKE = 1.75;

const FEED_ICON_MAP: Record<string, LucideIcon> = {
  // From scripts/seed-1m.mjs
  receipt: Receipt,
  dollar: DollarSign,
  mail: Mail,
  alert: AlertTriangle,
  kanban: Kanban,
  "user-plus": UserPlus,
  building: Building2,
  trophy: Trophy,
  ticket: Ticket,
  message: MessageSquare,
  refresh: RefreshCw,
  check: CheckCircle2,
  // From backend tests and docs/design.md (lowercased)
  file: FileText,
  note: FileText,
  card: CreditCard,
  creditcard: CreditCard,
};

export const FEED_ICON_OPTIONS: readonly string[] = Object.keys(FEED_ICON_MAP);

const FALLBACK_ICON: LucideIcon = CircleDot;

export function FeedItemIcon({ name, className }: { name: string | null | undefined; className?: string }) {
  const key = name?.trim().toLowerCase() ?? "";
  const Icon = FEED_ICON_MAP[key] ?? FALLBACK_ICON;
  return (
    <Icon
      size={ICON_SIZE}
      strokeWidth={ICON_STROKE}
      className={className}
      aria-hidden="true"
    />
  );
}
