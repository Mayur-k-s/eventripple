import { describe, expect, it } from "vitest";
import type { FeedItemResponse } from "../api/types";
import { getFeedRowDetails, titleContainsDetail } from "./feedDetails";

function makeItem(overrides: Partial<FeedItemResponse> = {}): FeedItemResponse {
  return {
    id: 1,
    eventId: 100,
    occurredAt: "2026-12-28T10:00:00.000Z",
    source: "billing",
    type: "invoice.created",
    actor: "Asha",
    actorId: "u-1",
    subject: "INV-104",
    renderedText: "Asha created invoice INV-104",
    icon: "file-text",
    notable: false,
    ...overrides,
  };
}

describe("titleContainsDetail", () => {
  it("matches case-insensitively with punctuation boundaries", () => {
    expect(titleContainsDetail("Payment of ₹12,000 received from Acme.", "acme")).toBe(true);
    expect(titleContainsDetail("Asha's invoice INV-104 was paid", "Asha")).toBe(true);
    expect(titleContainsDetail("Asha created invoice INV-104", "INV-104")).toBe(true);
  });

  it("does not falsely match shorter ID prefixes inside longer IDs", () => {
    expect(titleContainsDetail("Asha created invoice INV-104", "INV-10")).toBe(false);
    expect(titleContainsDetail("Updated by u-10", "u-1")).toBe(false);
  });
});

describe("getFeedRowDetails", () => {
  it("shows only source when title already contains person and ID", () => {
    expect(getFeedRowDetails(makeItem())).toEqual(["billing"]);
  });

  it("keeps person when missing from title", () => {
    const item = makeItem({ renderedText: "Payment of ₹12,000 received from Acme.", subject: "Acme" });
    expect(getFeedRowDetails(item)).toEqual(["billing", "Asha"]);
  });

  it("keeps ID when missing from title", () => {
    const item = makeItem({ renderedText: "Asha created an invoice" });
    expect(getFeedRowDetails(item)).toEqual(["billing", "INV-104"]);
  });

  it("keeps both person and ID when title lacks both", () => {
    const item = makeItem({ renderedText: "Invoice updated" });
    expect(getFeedRowDetails(item)).toEqual(["billing", "Asha", "INV-104"]);
  });

  it("falls back to actorId when actor is null and title lacks actorId", () => {
    const item = makeItem({ actor: null, actorId: "u-1", renderedText: "Invoice INV-104 updated by u-10" });
    expect(getFeedRowDetails(item)).toEqual(["billing", "u-1"]);
  });

  it("does not drop short ID when title only has a longer ID containing it", () => {
    const item = makeItem({ actor: "Asha", subject: "INV-10", renderedText: "Asha updated INV-104" });
    expect(getFeedRowDetails(item)).toEqual(["billing", "INV-10"]);
  });

  it("deduplicates identical source, person, and subject values", () => {
    const item = makeItem({ source: "Acme", actor: "acme", subject: "ACME", renderedText: "Updated" });
    expect(getFeedRowDetails(item)).toEqual(["Acme"]);
  });

  it("returns true for empty candidate and ignores blank source/person/subject", () => {
    expect(titleContainsDetail("Anything", "   ")).toBe(true);
    expect(getFeedRowDetails(makeItem({ source: "", actor: null, actorId: null, subject: null }))).toEqual([]);
  });
});
