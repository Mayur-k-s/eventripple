import { describe, expect, it } from "vitest";
import {
  buildHistorySearchParams,
  countActiveFilters,
  decodePersonOption,
  encodePersonOption,
  isDateRangeInvalid,
  isValidDateString,
  parseHistorySearchParams,
  toApiFeedParams,
} from "./historyFilters";

describe("historyFilters", () => {
  it("validates real calendar dates and rejects impossible ones", () => {
    expect(isValidDateString("2026-12-28")).toBe(true);
    expect(isValidDateString("2024-02-29")).toBe(true);
    expect(isValidDateString("2026-02-29")).toBe(false);
    expect(isValidDateString("2026-13-01")).toBe(false);
    expect(isValidDateString("not-a-date")).toBe(false);
  });

  it("parses valid URL params and drops conflicting actorId + actor or invalid dates", () => {
    expect(
      parseHistorySearchParams(
        new URLSearchParams("actorId=u-1&source=billing&type=invoice.created&from=2026-12-01&to=2026-12-28"),
      ),
    ).toEqual({
      actorKind: "actor_id",
      actorValue: "u-1",
      source: "billing",
      type: "invoice.created",
      from: "2026-12-01",
      to: "2026-12-28",
    });

    expect(
      parseHistorySearchParams(
        new URLSearchParams("actorId=u-1&actor=Asha&from=2026-02-31&to=bad"),
      ),
    ).toEqual({
      actorKind: "",
      actorValue: "",
      source: "",
      type: "",
      from: "",
      to: "",
    });
  });

  it("converts local from/to dates using exclusive start of next local day for to", () => {
    const params = toApiFeedParams({
      actorKind: "actor",
      actorValue: "Asha",
      source: "billing",
      type: "invoice.created",
      from: "2026-12-31",
      to: "2026-12-31",
    });

    expect(params.actor).toBe("Asha");
    expect(params.actorId).toBeUndefined();
    expect(params.from).toBe(new Date(2026, 11, 31, 0, 0, 0, 0).toISOString());
    expect(params.to).toBe(new Date(2027, 0, 1, 0, 0, 0, 0).toISOString());
  });

  it("detects when from is after to", () => {
    expect(
      isDateRangeInvalid({
        actorKind: "",
        actorValue: "",
        source: "",
        type: "",
        from: "2026-12-29",
        to: "2026-12-28",
      }),
    ).toBe(true);
    expect(
      isDateRangeInvalid({
        actorKind: "",
        actorValue: "",
        source: "",
        type: "",
        from: "2026-12-28",
        to: "2026-12-28",
      }),
    ).toBe(false);
  });

  it("builds URL params without setting both actorId and actor and counts active filters", () => {
    const filters = {
      actorKind: "actor_id" as const,
      actorValue: "u-9",
      source: "crm",
      type: "",
      from: "2026-12-01",
      to: "",
    };
    expect(buildHistorySearchParams(filters).toString()).toBe(
      "actorId=u-9&source=crm&from=2026-12-01",
    );
    expect(countActiveFilters(filters)).toBe(3);

    const encoded = encodePersonOption({ kind: "actor_id", value: "u-9", label: "Asha" });
    expect(decodePersonOption(encoded)).toEqual({ actorKind: "actor_id", actorValue: "u-9" });
    expect(decodePersonOption("actor:Guest User")).toEqual({
      actorKind: "actor",
      actorValue: "Guest User",
    });
  });
});
