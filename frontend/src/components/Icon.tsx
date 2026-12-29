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

const EVENT_TYPE_ICON_MAP: Record<string, LucideIcon> = {
  "invoice.created": FileText,
  "invoice.paid": Receipt,
  "payment.received": DollarSign,
  "customer.added": UserPlus,
  "deal.won": Trophy,
  "ticket.opened": Ticket,
  "ticket.closed": CheckCircle2,
  "ticket.resolved": CheckCircle2,
  "alert.raised": AlertTriangle,
};

export const FEED_ICON_OPTIONS: readonly string[] = Object.keys(FEED_ICON_MAP);

const FALLBACK_ICON: LucideIcon = CircleDot;

export function FeedItemIcon({
  name,
  eventType,
  className,
}: {
  name?: string | null;
  eventType?: string | null;
  className?: string;
}) {
  const iconKey = name?.trim().toLowerCase() ?? "";
  const typeKey = eventType?.trim().toLowerCase() ?? "";
  const Icon = FEED_ICON_MAP[iconKey] ?? EVENT_TYPE_ICON_MAP[typeKey] ?? FALLBACK_ICON;
  return (
    <Icon
      size={ICON_SIZE}
      strokeWidth={ICON_STROKE}
      className={className}
      aria-hidden="true"
    />
  );
}
