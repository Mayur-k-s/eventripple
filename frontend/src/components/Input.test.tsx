import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Input, Select, Textarea } from "./Input";

describe("Input, Textarea, and Select accessibility props", () => {
  it("links hint and error messages with aria-describedby and aria-invalid", () => {
    const { rerender } = render(<Input label="Name" hint="Shown in feed" />);
    const input = screen.getByLabelText("Name");
    expect(input).not.toHaveAttribute("aria-invalid");
    expect(input).toHaveAttribute("aria-describedby", expect.stringContaining("-hint"));
    expect(screen.getByText("Shown in feed")).toBeInTheDocument();

    rerender(<Input label="Name" error="is required" />);
    expect(screen.getByLabelText("Name")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("alert")).toHaveTextContent("Error: is required");
  });

  it("supports hint and error on Textarea and Select with auto-generated ids", () => {
    render(
      <>
        <Textarea label="Payload" hint="JSON object" />
        <Textarea label="Notes" error="too long" />
        <Select label="Source" hint="Pick one">
          <option value="billing">billing</option>
        </Select>
        <Select label="Type" error="required">
          <option value="">All</option>
        </Select>
      </>,
    );
    expect(screen.getByLabelText("Payload")).toHaveAttribute("aria-describedby", expect.stringContaining("-hint"));
    expect(screen.getByLabelText("Notes")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("Source")).toHaveAttribute("aria-describedby", expect.stringContaining("-hint"));
    expect(screen.getByLabelText("Type")).toHaveAttribute("aria-invalid", "true");
  });
});
