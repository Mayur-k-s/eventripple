export interface DayGroup<T> {
  dateKey: string;
  heading: string;
  items: T[];
}

const WEEKDAY_MONTH_DAY_FORMATTER = new Intl.DateTimeFormat("en-GB", {
  weekday: "short",
  day: "numeric",
  month: "short",
});

export function formatTime(isoString: string): string {
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) {
    return isoString;
  }
  return date.toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  });
}

export function formatShortTime(isoString: string): string {
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) {
    return isoString;
  }
  return date.toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });
}

export function getLocalDateKey(date: Date): string {
  const year = String(date.getFullYear()).padStart(4, "0");
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function parseDateKey(dateKey: string): { year: number; month: number; day: number } | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateKey);
  if (!match) {
    return null;
  }
  return {
    year: Number(match[1]),
    month: Number(match[2]),
    day: Number(match[3]),
  };
}

export function formatDayHeading(dateKey: string, todayKey: string): string {
  if (dateKey === todayKey) {
    return "Today";
  }

  const todayParts = parseDateKey(todayKey);
  if (todayParts) {
    const yesterday = new Date(todayParts.year, todayParts.month - 1, todayParts.day - 1);
    if (dateKey === getLocalDateKey(yesterday)) {
      return "Yesterday";
    }
  }

  const parts = parseDateKey(dateKey);
  if (!parts) {
    return dateKey;
  }

  const date = new Date(parts.year, parts.month - 1, parts.day);
  const formattedParts = WEEKDAY_MONTH_DAY_FORMATTER.formatToParts(date);
  const weekday = formattedParts.find((p) => p.type === "weekday")?.value ?? "";
  const day = formattedParts.find((p) => p.type === "day")?.value ?? String(parts.day);
  const month = formattedParts.find((p) => p.type === "month")?.value ?? "";
  const base = `${weekday}, ${day} ${month}`.trim();

  if (todayParts && parts.year !== todayParts.year) {
    return `${base} ${parts.year}`;
  }
  return base;
}

export function msUntilNextLocalMidnight(now: Date = new Date()): number {
  const nextMidnight = new Date(
    now.getFullYear(),
    now.getMonth(),
    now.getDate() + 1,
    0,
    0,
    0,
    50,
  );
  return Math.max(1000, nextMidnight.getTime() - now.getTime());
}

export function groupItemsByLocalDay<T extends { occurredAt: string }>(
  items: T[],
  todayKey: string,
): DayGroup<T>[] {
  const buckets = new Map<string, T[]>();

  for (const item of items) {
    const date = new Date(item.occurredAt);
    const key = Number.isNaN(date.getTime()) ? "unknown" : getLocalDateKey(date);
    const existing = buckets.get(key);
    if (existing) {
      existing.push(item);
    } else {
      buckets.set(key, [item]);
    }
  }

  const sortedKeys = Array.from(buckets.keys()).sort((a, b) => {
    if (a === "unknown") return 1;
    if (b === "unknown") return -1;
    return b.localeCompare(a);
  });

  return sortedKeys.map((dateKey) => ({
    dateKey,
    heading: dateKey === "unknown" ? "Unknown date" : formatDayHeading(dateKey, todayKey),
    items: buckets.get(dateKey) ?? [],
  }));
}
