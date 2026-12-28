import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Button } from "./Button";

describe("Button", () => {
  it("renders primary, secondary, and danger variants", () => {
    const { rerender } = render(<Button variant="primary">Save</Button>);
    expect(screen.getByRole("button", { name: "Save" })).toBeEnabled();

    rerender(<Button variant="secondary">Cancel</Button>);
    expect(screen.getByRole("button", { name: "Cancel" })).toBeEnabled();

    rerender(<Button variant="danger">Delete</Button>);
    expect(screen.getByRole("button", { name: "Delete" })).toBeEnabled();
  });

  it("disables button and sets aria-busy when loading", () => {
    render(
      <Button variant="primary" loading loadingLabel="Saving...">
        Save
      </Button>,
    );
    const btn = screen.getByRole("button", { name: "Saving..." });
    expect(btn).toBeDisabled();
    expect(btn).toHaveAttribute("aria-busy", "true");
  });
});
