import { fireEvent, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

describe("RegisterPage", () => {
  it("shows live password checks, reveals Create account only when valid, handles 409/field errors, and registers", async () => {
    const token = makeFakeJwt({
      sub: "new@example.com",
      name: "Neha",
      email: "new@example.com",
      roles: ["USER"],
      exp: futureExp(3600),
    });

    vi.spyOn(apiClient, "register")
      .mockRejectedValueOnce(new ApiError(409, "CONFLICT", "An account with this email already exists."))
      .mockRejectedValueOnce(
        new ApiError(400, "VALIDATION_ERROR", "Validation failed", [
          { field: "email", message: "must be a valid email address" },
        ]),
      )
      .mockResolvedValueOnce({
        accessToken: token,
        expiresAt: new Date(futureExp(3600) * 1000).toISOString(),
        user: { id: 2, email: "new@example.com", displayName: "Neha", role: "USER" },
      });
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 0 });
    vi.spyOn(apiClient, "getFeedAnalytics").mockResolvedValue({
      hours: 72,
      from: "2026-12-28T10:00:00Z",
      to: "2026-12-31T10:00:00Z",
      buckets: [],
      total: 0,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderWithDataRouter("/register");

    // Old byte hint is gone; Create account button stays hidden until all required fields and rules pass.
    expect(screen.queryByText(/UTF-8 bytes/i)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Create account" })).not.toBeInTheDocument();
    expect(
      screen.getByText(/Fill in all required fields and meet every password rule/),
    ).toBeInTheDocument();

    // Direct form submit (e.g., pressing Enter) still enforces all mandatory fields & password rules.
    fireEvent.submit(document.querySelector("form")!);
    expect(screen.getByText(/Enter your name\./)).toBeInTheDocument();
    expect(screen.getByText(/Enter a valid email address\./)).toBeInTheDocument();
    expect(screen.getByText(/Meet all password requirements below\./)).toBeInTheDocument();

    await user.type(screen.getByLabelText("Full name *"), "Neha");
    expect(screen.queryByText(/Enter your name\./)).not.toBeInTheDocument();
    await user.type(screen.getByLabelText("Email *"), "new@example.com");
    expect(screen.queryByText(/Enter a valid email address\./)).not.toBeInTheDocument();
    await user.type(screen.getByLabelText("Password *"), "short1!");
    expect(screen.queryByText(/Meet all password requirements below\./)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Create account" })).not.toBeInTheDocument();
    expect(screen.getByText("8 to 72 characters").closest("li")).toHaveAttribute("data-met", "false");
    expect(screen.getByText(/At least one letter/).closest("li")).toHaveAttribute("data-met", "true");
    expect(screen.getByText(/At least one number/).closest("li")).toHaveAttribute("data-met", "true");
    expect(screen.getByText(/At least one special/).closest("li")).toHaveAttribute("data-met", "true");

    await user.clear(screen.getByLabelText("Password *"));
    await user.type(screen.getByLabelText("Password *"), "Safe-Pass1!");
    const submitBtn = screen.getByRole("button", { name: "Create account" });
    expect(submitBtn).toBeVisible();

    await user.click(submitBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("already exists");

    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByText(/must be a valid email address/)).toBeInTheDocument();
    await user.type(screen.getByLabelText("Email *"), "m");
    expect(screen.queryByText(/must be a valid email address/)).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByRole("link", { name: "Live feed" })).toBeInTheDocument();
    expect(await screen.findByRole("heading", { name: "Latest" })).toBeInTheDocument();
    expect(screen.getAllByText(/Neha, member/).length).toBeGreaterThanOrEqual(1);
  });
});
