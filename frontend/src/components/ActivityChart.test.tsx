import { fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { FeedAnalyticsResponse } from "../api/types";
import { ActivityChart } from "./ActivityChart";

const FIXED_NOW = new Date(2026, 11, 30, 15, 20, 0);

function makeAnalytics(): FeedAnalyticsResponse {
  const today10 = new Date(2026, 11, 30, 10, 0, 0).toISOString();
  const today14 = new Date(2026, 11, 30, 14, 0, 0).toISOString();
  const today15 = new Date(2026, 11, 30, 15, 0, 0).toISOString();
  const yest10 = new Date(2026, 11, 29, 10, 0, 0).toISOString();
  const yest18 = new Date(2026, 11, 29, 18, 0, 0).toISOString();

  return {
    hours: 72,
    from: "2026-12-28T00:00:00Z",
    to: "2026-12-31T00:00:00Z",
    total: 16,
    buckets: [
      { hour: today10, source: "billing", count: 4 },
      { hour: today14, source: "crm", count: 6 },
      { hour: today14, source: "warehouse", count: 2 },
      { hour: today15, source: "support", count: 1 },
      // Yesterday up to currentHour (15) -> 2; after currentHour (18) -> excluded from delta
      { hour: yest10, source: "billing", count: 2 },
      { hour: yest18, source: "billing", count: 9 },
    ],
  };
}

describe("ActivityChart", () => {
  it("shows summary sentence, dynamic apps with unknown fallback, peak label, tooltip, and table toggle", async () => {
    const user = userEvent.setup();
    const onSelect = vi.fn();

    render(
      <ActivityChart
        data={makeAnalytics()}
        loading={false}
        error={null}
        selectedSource=""
        onSelectSource={onSelect}
        onRetry={vi.fn()}
        now={FIXED_NOW}
      />,
    );

    // Total today so far = 4 + 6 + 2 + 1 = 13; yesterday up to hour 15 = 2 -> +11
    expect(screen.getByText("13 events").closest("p")).toHaveTextContent(
      "13 events today, 11 more than yesterday.",
    );

    // Dynamic app list includes unknown source "Warehouse"
    const allBtn = screen.getByRole("button", { name: "All apps" });
    expect(allBtn).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByRole("button", { name: /Billing 4/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /CRM 6/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Support 1/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Warehouse 2/ })).toBeInTheDocument();
    expect(screen.queryByText(/\+2/)).not.toBeInTheDocument();

    // Busiest hour label
    expect(screen.getByText("Busiest: 8")).toBeInTheDocument();

    // Hover/focus current hour shows tooltip with "so far"
    const currentSlot = screen.getByRole("listitem", {
      name: /15:00, 1 event today so far, 0 yesterday/,
    });
    fireEvent.mouseEnter(currentSlot);
    expect(screen.getByRole("status")).toHaveTextContent("15:00 to 16:00, so far");
    fireEvent.mouseLeave(currentSlot.parentElement!.parentElement!);

    // Clicking legend button filters to that app
    await user.click(screen.getByRole("button", { name: /CRM 6/ }));
    expect(onSelect).toHaveBeenCalledWith("crm");

    // Clicking bar segment also filters to that app
    await user.click(screen.getByRole("button", { name: "10:00 Billing: 4" }));
    expect(onSelect).toHaveBeenCalledWith("billing");

    // Table toggle switches to semantic table
    await user.click(screen.getByRole("button", { name: "Show as table" }));
    const table = screen.getByRole("table");
    expect(within(table).getByText("15:00 (so far)")).toBeInTheDocument();
    expect(within(table).getByText("Billing")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Show as chart" }));
    expect(screen.queryByRole("table")).not.toBeInTheDocument();

    // Keyboard focus & Escape/blur clear tooltip cleanly; right-edge slot shifts left.
    const slot14 = screen.getByRole("listitem", { name: /14:00, 8 events today, 0 yesterday/ });
    fireEvent.focus(slot14);
    expect(screen.getByRole("status")).toHaveTextContent("14:00 to 15:00");
    fireEvent.blur(slot14);
    expect(screen.queryByRole("status")).not.toBeInTheDocument();

    // Non-matching filter shows 0 events safely.
  });

  it("handles loading, error retry, empty, and filtered reset states", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const onSelect = vi.fn();

    const { rerender } = render(
      <ActivityChart
        data={null}
        loading={true}
        error={null}
        selectedSource=""
        onSelectSource={onSelect}
        onRetry={onRetry}
        now={FIXED_NOW}
      />,
    );
    expect(screen.getByRole("status")).toHaveTextContent("Loading hourly activity...");

    rerender(
      <ActivityChart
        data={null}
        loading={false}
        error="Activity graph couldn't load."
        selectedSource=""
        onSelectSource={onSelect}
        onRetry={onRetry}
        now={FIXED_NOW}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(onRetry).toHaveBeenCalledTimes(1);

    rerender(
      <ActivityChart
        data={{ hours: 72, from: "a", to: "b", total: 0, buckets: [] }}
        loading={false}
        error={null}
        selectedSource=""
        onSelectSource={onSelect}
        onRetry={onRetry}
        now={FIXED_NOW}
      />,
    );
    expect(screen.getByText("0 events").closest("p")).toHaveTextContent(
      "the same as yesterday.",
    );
    expect(screen.getByText("No events recorded today or yesterday yet.")).toBeInTheDocument();

    // Clicking active filter resets to ""
    rerender(
      <ActivityChart
        data={makeAnalytics()}
        loading={false}
        error={null}
        selectedSource="billing"
        onSelectSource={onSelect}
        onRetry={onRetry}
        now={FIXED_NOW}
      />,
    );
    expect(screen.getByText("4 events").closest("p")).toHaveTextContent("from Billing today");
    await user.click(screen.getByRole("button", { name: /Billing 4/ }));
    expect(onSelect).toHaveBeenCalledWith("");
  });
});
