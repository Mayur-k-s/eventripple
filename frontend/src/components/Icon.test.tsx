import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { FeedItemIcon } from "./Icon";

describe("FeedItemIcon", () => {
  it("renders aria-hidden svg icons for known backend values and fallback", () => {
    const names = ["receipt", "dollar", "File", "CreditCard", "alert", "unknown-icon", null];
    for (const name of names) {
      const { container, unmount } = render(<FeedItemIcon name={name} />);
      const svg = container.querySelector("svg");
      expect(svg).not.toBeNull();
      expect(svg).toHaveAttribute("aria-hidden", "true");
      expect(svg).toHaveAttribute("width", "16");
      expect(svg).toHaveAttribute("height", "16");
      unmount();
    }
  });

  it("uses the same fallback icon for null and unknown names", () => {
    const nullRender = render(<FeedItemIcon name={null} />);
    const unknownRender = render(<FeedItemIcon name="does-not-exist" />);
    expect(nullRender.container.innerHTML).toBe(unknownRender.container.innerHTML);
  });
});
