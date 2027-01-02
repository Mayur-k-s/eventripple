import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ErrorBoundary } from "./ErrorBoundary";

function Boom({ shouldThrow }: { shouldThrow: () => boolean }) {
  if (shouldThrow()) {
    throw new Error("internal-secret-token=xyz");
  }
  return <p>Recovered content</p>;
}

describe("ErrorBoundary", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("renders children when there is no error", () => {
    render(
      <ErrorBoundary>
        <Boom shouldThrow={() => false} />
      </ErrorBoundary>,
    );
    expect(screen.getByText("Recovered content")).toBeInTheDocument();
  });

  it("shows friendly fallback without leaking error text or tokens and recovers on retry", async () => {
    vi.spyOn(console, "error").mockImplementation(() => {});
    const user = userEvent.setup();
    let throwing = true;

    render(
      <ErrorBoundary>
        <Boom shouldThrow={() => throwing} />
      </ErrorBoundary>,
    );
    expect(screen.getByRole("alert")).toHaveTextContent("Something went wrong");
    expect(screen.queryByText(/internal-secret-token/)).not.toBeInTheDocument();

    throwing = false;
    await user.click(screen.getByRole("button", { name: "Try again" }));
    expect(screen.getByText("Recovered content")).toBeInTheDocument();
  });
});
