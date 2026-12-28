import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { PlaceholderPage } from "./PlaceholderPage";

describe("PlaceholderPage", () => {
  it("renders title and description inside a semantic section", () => {
    render(<PlaceholderPage title="Failed events" description="Coming soon." />);
    expect(screen.getByRole("heading", { name: "Failed events" })).toBeInTheDocument();
    expect(screen.getByText("Coming soon.")).toBeInTheDocument();
  });
});
