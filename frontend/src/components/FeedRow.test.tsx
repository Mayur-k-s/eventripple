import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { FeedItemResponse } from "../api/types";
import { FeedRow } from "./FeedRow";

function makeItem(overrides: Partial<FeedItemResponse> = {}): FeedItemResponse {
  return {
    id: 1,
    eventId: 10,
    occurredAt: "2026-12-28T10:00:00.000Z",
    source: "billing",
    type: "payment.received",
    actor: "Asha",
    actorId: "u-1",
    subject: "Acme",
    renderedText: "Payment received from Acme",
    icon: "dollar",
    notable: true,
    ...overrides,
  };
}

describe("FeedRow", () => {
  it("renders non-interactive row without tabIndex or click handler", async () => {
    const user = userEvent.setup();
    render(<FeedRow item={makeItem({ notable: false })} />);
    const row = screen.getByRole("article");
    expect(row).not.toHaveAttribute("tabindex");
    expect(row).toHaveAttribute("data-active", "false");
    await user.click(row);
  });

  it("supports click, Enter, Space, and ignores other keys when onSelect is provided", async () => {
    const onSelect = vi.fn();
    const user = userEvent.setup();
    render(<FeedRow item={makeItem()} isNew isActive onSelect={onSelect} />);

    const row = screen.getByRole("article");
    expect(row).toHaveAttribute("tabindex", "0");
    expect(row).toHaveAttribute("data-active", "true");
    expect(row).toHaveAttribute("aria-current", "true");
    expect(row).toHaveAttribute("data-new", "true");

    await user.click(row);
    expect(onSelect).toHaveBeenCalledTimes(1);

    row.focus();
    await user.keyboard("{Enter}");
    expect(onSelect).toHaveBeenCalledTimes(2);

    await user.keyboard(" ");
    expect(onSelect).toHaveBeenCalledTimes(3);

    await user.keyboard("x");
    expect(onSelect).toHaveBeenCalledTimes(3);
  });
});
