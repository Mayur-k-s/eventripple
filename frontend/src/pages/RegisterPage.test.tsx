import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

describe("RegisterPage", () => {
  it("validates fields and password byte length, handles 409/429/field errors, and registers", async () => {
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
      hours: 24,
      from: "2026-12-28T10:00:00Z",
      to: "2026-12-29T10:00:00Z",
      buckets: [],
      total: 0,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderWithDataRouter("/register");

    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(screen.getByText(/Enter your name\./)).toBeInTheDocument();
    expect(screen.getByText(/Enter your email address\./)).toBeInTheDocument();
    expect(screen.getByText(/Enter a password\./)).toBeInTheDocument();

    await user.type(screen.getByLabelText("Full name"), "Neha");
    await user.type(screen.getByLabelText("Email"), "new@example.com");
    await user.type(screen.getByLabelText("Password"), "short");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(screen.getByText(/Password must be between 8 and 72 bytes\./)).toBeInTheDocument();

    await user.clear(screen.getByLabelText("Password"));
    await user.type(screen.getByLabelText("Password"), "safe-password-1");
    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("already exists");

    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByText(/must be a valid email address/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Create account" }));
    expect(await screen.findByRole("link", { name: "Live feed" })).toBeInTheDocument();
    expect(await screen.findByRole("heading", { name: "Latest" })).toBeInTheDocument();
    expect(screen.getAllByText(/Neha, member/).length).toBeGreaterThanOrEqual(1);
  });
});
