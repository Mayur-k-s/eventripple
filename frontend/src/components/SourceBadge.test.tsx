import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { FeedItemIcon } from "./Icon";
import { SourceBadge } from "./SourceBadge";

describe("SourceBadge", () => {
  it("renders app colour square paired with friendly name for billing, crm, support, and unknown", () => {
    render(
      <div>
        <SourceBadge source="billing" />
        <SourceBadge source="crm" />
        <SourceBadge source="support" />
        <SourceBadge source="custom-app" />
        <SourceBadge source="" />
      </div>,
    );

    expect(screen.getByText("Billing").closest("[data-source]")).toHaveAttribute(
      "data-source",
      "billing",
    );
    expect(screen.getByText("CRM").closest("[data-source]")).toHaveAttribute(
      "data-source",
      "crm",
    );
    expect(screen.getByText("Support").closest("[data-source]")).toHaveAttribute(
      "data-source",
      "support",
    );
    expect(screen.getByText("Custom-app").closest("[data-source]")).toHaveAttribute(
      "data-source",
      "custom-app",
    );
    expect(screen.getByText("Unknown app").closest("[data-source]")).toHaveAttribute(
      "data-source",
      "unknown",
    );
  });

  it("falls back to eventType icon mapping and neutral icon when icon name is omitted", () => {
    const { container } = render(
      <div>
        <FeedItemIcon eventType="payment.received" />
        <FeedItemIcon eventType="deal.won" />
        <FeedItemIcon name="unknown-icon" eventType="unknown.type" />
      </div>,
    );
    expect(container.querySelectorAll("svg")).toHaveLength(3);
  });
});
