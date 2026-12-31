import type {
  EventStatus,
  FailedEventStatus,
  NotificationStatus,
} from "../api/types";

export const SESSION_ENDED_MESSAGE = "Your session has ended. Sign in again.";

const APP_DISPLAY_NAMES: Record<string, string> = {
  billing: "Billing",
  crm: "CRM",
  support: "Support",
  mail: "Mail",
  hr: "HR",
};

const APP_COLORS: Record<string, string> = {
  billing: "#0e7a56",
  crm: "#6b3fc4",
  support: "#a85310",
  mail: "#1d5b8c",
  hr: "#0f766e",
};

export const UNKNOWN_APP_COLOR = "#53606b";

export function normalizeAppKey(source: string | null | undefined): string {
  return (source ?? "").trim().toLowerCase();
}

export function formatAppName(source: string | null | undefined): string {
  const raw = (source ?? "").trim();
  if (!raw) {
    return "Unknown app";
  }
  const key = raw.toLowerCase();
  if (APP_DISPLAY_NAMES[key]) {
    return APP_DISPLAY_NAMES[key];
  }
  return raw.charAt(0).toUpperCase() + raw.slice(1);
}

export function getAppColor(source: string | null | undefined): string {
  const key = normalizeAppKey(source);
  return APP_COLORS[key] ?? UNKNOWN_APP_COLOR;
}

const FRIENDLY_EVENT_TYPES: Record<string, string> = {
  "payment.received": "Payment received",
  "invoice.created": "Invoice created",
  "invoice.paid": "Invoice paid",
  "customer.added": "Customer added",
  "deal.won": "Deal won",
  "ticket.opened": "Ticket opened",
  "ticket.closed": "Ticket closed",
  "ticket.resolved": "Ticket resolved",
  "mail.sent": "Mail sent",
  "mail.bounced": "Mail bounced",
  "leave.requested": "Leave requested",
  "leave.approved": "Leave approved",
  "alert.raised": "Alert raised",
};

export function formatEventType(type: string | null | undefined): string {
  const raw = (type ?? "").trim();
  if (!raw) {
    return "Event";
  }
  const lower = raw.toLowerCase();
  if (FRIENDLY_EVENT_TYPES[lower]) {
    return FRIENDLY_EVENT_TYPES[lower];
  }
  const words = lower.replace(/[._-]+/g, " ").trim();
  return words ? words.charAt(0).toUpperCase() + words.slice(1) : raw;
}

export function formatEventStatus(status: EventStatus): string {
  switch (status) {
    case "RECEIVED":
      return "Waiting to process";
    case "PROCESSED":
      return "In feed";
    case "FAILED":
      return "Failed";
  }
}

export function formatDeliveryStatus(status: NotificationStatus): string {
  switch (status) {
    case "PENDING":
      return "Waiting";
    case "SENT":
      return "Sent";
    case "FAILED":
      return "Failed";
  }
}

export function formatFailedStatus(status: FailedEventStatus): string {
  switch (status) {
    case "FAILED":
      return "Needs retry";
    case "REPLAYED":
      return "Tried again";
  }
}

const ICON_LABELS: Record<string, string> = {
  receipt: "Receipt",
  dollar: "Money",
  mail: "Mail",
  alert: "Warning",
  kanban: "Board",
  "user-plus": "New person",
  building: "Company",
  trophy: "Trophy",
  ticket: "Ticket",
  message: "Message",
  refresh: "Refresh",
  check: "Check mark",
  file: "Document",
  note: "Note",
  card: "Card",
  creditcard: "Credit card",
};

export function formatIconLabel(iconName: string | null | undefined): string {
  const raw = (iconName ?? "").trim();
  if (!raw) {
    return "Default";
  }
  return ICON_LABELS[raw.toLowerCase()] ?? raw;
}

export interface TextSegment {
  text: string;
  bold: boolean;
}

const MONEY_PATTERN =
  /(?:[₹$€£¥]|(?:INR|USD|EUR|GBP)\s)\s?\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|(?:[₹$€£¥]|(?:INR|USD|EUR|GBP)\s)\s?\d+(?:\.\d{1,2})?/g;

const WORD_CHAR_RE = /[\p{L}\p{N}]/u;

function isWordBoundary(text: string, start: number, end: number): boolean {
  const before = start === 0 ? undefined : text[start - 1];
  const after = end >= text.length ? undefined : text[end];
  return (
    (before === undefined || !WORD_CHAR_RE.test(before)) &&
    (after === undefined || !WORD_CHAR_RE.test(after))
  );
}

/**
 * Safely splits renderedText into plain and bold segments for the subject
 * and any money amounts, without ever using HTML injection.
 */
export function highlightFeedText(
  renderedText: string,
  subject: string | null | undefined,
): TextSegment[] {
  if (!renderedText) {
    return [];
  }

  const ranges: Array<{ start: number; end: number }> = [];

  MONEY_PATTERN.lastIndex = 0;
  let match: RegExpExecArray | null;
  while ((match = MONEY_PATTERN.exec(renderedText)) !== null) {
    if (match[0].length > 0) {
      ranges.push({ start: match.index, end: match.index + match[0].length });
    }
  }

  const cleanSubject = (subject ?? "").trim();
  if (cleanSubject.length > 0) {
    const lowerText = renderedText.toLowerCase();
    const lowerSubject = cleanSubject.toLowerCase();
    let idx = 0;
    while (idx <= lowerText.length - lowerSubject.length) {
      const found = lowerText.indexOf(lowerSubject, idx);
      if (found === -1) {
        break;
      }
      const end = found + lowerSubject.length;
      if (isWordBoundary(renderedText, found, end)) {
        ranges.push({ start: found, end });
      }
      idx = found + 1;
    }
  }

  if (ranges.length === 0) {
    return [{ text: renderedText, bold: false }];
  }

  ranges.sort((a, b) => a.start - b.start || b.end - a.end);
  const merged: Array<{ start: number; end: number }> = [];
  for (const r of ranges) {
    const last = merged[merged.length - 1];
    if (!last || r.start >= last.end) {
      merged.push({ ...r });
    } else if (r.end > last.end) {
      last.end = r.end;
    }
  }

  const segments: TextSegment[] = [];
  let cursor = 0;
  for (const r of merged) {
    if (r.start > cursor) {
      segments.push({ text: renderedText.slice(cursor, r.start), bold: false });
    }
    segments.push({ text: renderedText.slice(r.start, r.end), bold: true });
    cursor = r.end;
  }
  if (cursor < renderedText.length) {
    segments.push({ text: renderedText.slice(cursor), bold: false });
  }
  return segments;
}

export const TEMPLATE_VARIABLES: ReadonlyArray<{ token: string; label: string }> = [
  { token: "{{actor}}", label: "Person" },
  { token: "{{actor|title}}", label: "Person (capitalised)" },
  { token: "{{subject}}", label: "Subject" },
  { token: "{{data.amount|money:data.currency}}", label: "Amount" },
  { token: "{{data.customer}}", label: "Customer" },
  { token: "{{source}}", label: "App" },
  { token: "{{type}}", label: "Event type" },
  { token: "{{occurredAt}}", label: "Time" },
];
