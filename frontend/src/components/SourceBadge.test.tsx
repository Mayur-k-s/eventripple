import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { FeedItemIcon } from "./Icon";
import { SourceBadge, getSourceTone } from "./SourceBadge";

describe("SourceBadge", () => {
  it("maps billing, crm, support, and unknown sources to distinct tones with text", () => {
    expect(getSourceTone("billing")).toBe("billing");
    expect(getSourceTone("CRM")).toBe("crm");
    expect(getSourceTone(" support ")).toBe("support");
    expect(getSourceTone("warehouse")).toBe("neutral");
    expect(getSourceTone(null)).toBe("neutral");

    render(
      <div>
        <SourceBadge source="billing" />
        <SourceBadge source="crm" />
        <SourceBadge source="support" />
        <SourceBadge source="custom-app" />
        <SourceBadge source="" />
      </div>,
    );

    expect(screen.getByText("billing").closest("[data-source-tone]")).toHaveAttribute(
      "data-source-tone",
      "billing",
    );
    expect(screen.getByText("crm").closest("[data-source-tone]")).toHaveAttribute(
      "data-source-tone",
      "crm",
    );
    expect(screen.getByText("support").closest("[data-source-tone]")).toHaveAttribute(
      "data-source-tone",
      "support",
    );
    expect(screen.getByText("custom-app").closest("[data-source-tone]")).toHaveAttribute(
      "data-source-tone",
      "neutral",
    );
    expect(screen.getByText("unknown").closest("[data-source-tone]")).toHaveAttribute(
      "data-source-tone",
      "neutral",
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
