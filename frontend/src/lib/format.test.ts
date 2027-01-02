import { describe, expect, it } from "vitest";
import {
  formatDayHeading,
  formatShortTime,
  formatTime,
  getLocalDateKey,
  groupItemsByLocalDay,
  msUntilNextLocalMidnight,
} from "./format";

function localIso(year: number, month1: number, day: number, hour: number, minute = 0): string {
  return new Date(year, month1 - 1, day, hour, minute, 0, 0).toISOString();
}

describe("formatDayHeading", () => {
  it("labels Today, Yesterday, same-year date, and other-year date", () => {
    expect(formatDayHeading("2026-12-28", "2026-12-28")).toBe("Today");
    expect(formatDayHeading("2026-12-27", "2026-12-28")).toBe("Yesterday");
    expect(formatDayHeading("2026-12-26", "2026-12-28")).toBe("Sat, 26 Dec");
    expect(formatDayHeading("2025-12-31", "2026-12-28")).toBe("Wed, 31 Dec 2025");
  });

  it("handles year boundary around New Year", () => {
    expect(formatDayHeading("2026-12-31", "2027-01-01")).toBe("Yesterday");
    expect(formatDayHeading("2026-12-30", "2027-01-01")).toBe("Wed, 30 Dec 2026");
    expect(formatDayHeading("2027-01-01", "2027-01-01")).toBe("Today");
  });
});

describe("groupItemsByLocalDay", () => {
  it("groups items by local calendar day in newest-first order", () => {
    const items = [
      { id: 1, occurredAt: localIso(2026, 12, 28, 16, 15) },
      { id: 2, occurredAt: localIso(2026, 12, 28, 0, 5) },
      { id: 3, occurredAt: localIso(2026, 12, 27, 23, 55) },
      { id: 4, occurredAt: localIso(2026, 12, 26, 12, 0) },
      { id: 5, occurredAt: localIso(2025, 12, 31, 18, 0) },
    ];

    const groups = groupItemsByLocalDay(items, "2026-12-28");
    expect(groups.map((g) => [g.dateKey, g.heading, g.items.map((i) => i.id)])).toEqual([
      ["2026-12-28", "Today", [1, 2]],
      ["2026-12-27", "Yesterday", [3]],
      ["2026-12-26", "Sat, 26 Dec", [4]],
      ["2025-12-31", "Wed, 31 Dec 2025", [5]],
    ]);
  });

  it("merges items sharing a local day into a single group even when out of order", () => {
    const items = [
      { id: 1, occurredAt: localIso(2026, 12, 28, 10, 0) },
      { id: 2, occurredAt: localIso(2026, 12, 27, 10, 0) },
      { id: 3, occurredAt: localIso(2026, 12, 28, 9, 0) },
    ];

    const groups = groupItemsByLocalDay(items, "2026-12-28");
    expect(groups.map((g) => [g.heading, g.items.map((i) => i.id)])).toEqual([
      ["Today", [1, 3]],
      ["Yesterday", [2]],
    ]);
  });

  it("computes local date key without UTC drift", () => {
    expect(getLocalDateKey(new Date(2026, 11, 28, 0, 1, 0))).toBe("2026-12-28");
    expect(getLocalDateKey(new Date(2026, 11, 27, 23, 59, 0))).toBe("2026-12-27");
  });
});

describe("msUntilNextLocalMidnight", () => {
  it("returns milliseconds until just after the next local midnight", () => {
    const justBeforeMidnight = new Date(2026, 11, 28, 23, 59, 50, 0);
    expect(msUntilNextLocalMidnight(justBeforeMidnight)).toBe(10_050);
  });

  it("clamps to at least 1000ms to avoid busy loops", () => {
    const rightAtMidnight = new Date(2026, 11, 28, 23, 59, 59, 900);
    expect(msUntilNextLocalMidnight(rightAtMidnight)).toBe(1000);
  });

  it("handles invalid date strings and unknown date groups cleanly", () => {
    expect(formatTime("not-a-date")).toBe("not-a-date");
    expect(formatShortTime("not-a-date")).toBe("not-a-date");
    expect(formatDayHeading("invalid-key", "2026-12-28")).toBe("invalid-key");
    expect(formatDayHeading("2026-12-26", "bad-today")).toBe("Sat, 26 Dec");
    const groups = groupItemsByLocalDay(
      [
        { id: 1, occurredAt: "bad-iso" },
        { id: 3, occurredAt: "also-bad" },
        { id: 2, occurredAt: localIso(2026, 12, 28, 10, 0) },
      ],
      "2026-12-28",
    );
    expect(groups.map((g) => [g.heading, g.items.length])).toEqual([
      ["Today", 1],
      ["Unknown date", 2],
    ]);
    const reversed = groupItemsByLocalDay(
      [
        { id: 2, occurredAt: localIso(2026, 12, 28, 10, 0) },
        { id: 1, occurredAt: "bad-iso" },
      ],
      "2026-12-28",
    );
    expect(reversed.map((g) => g.heading)).toEqual(["Today", "Unknown date"]);
  });
});
