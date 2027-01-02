import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

describe("LoginPage", () => {
  it("validates blank fields, handles 401/429/network errors, and signs in", async () => {
    const token = makeFakeJwt({
      sub: "asha@example.com",
      name: "Asha Rao",
      email: "asha@example.com",
      roles: ["USER"],
      exp: futureExp(3600),
    });

    vi.spyOn(apiClient, "login")
      .mockRejectedValueOnce(new ApiError(401, "INVALID_CREDENTIALS", "Invalid email or password."))
      .mockRejectedValueOnce(new ApiError(429, "RATE_LIMITED", "Too many attempts. Please try again later."))
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({
        accessToken: token,
        expiresAt: new Date(futureExp(3600) * 1000).toISOString(),
        user: { id: 1, email: "asha@example.com", displayName: "Asha Rao", role: "USER" },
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
    renderWithDataRouter("/login");

    // Client-side validation.
    await user.click(screen.getByRole("button", { name: "Sign in" }));
    expect(screen.getByText(/Enter your email address\./)).toBeInTheDocument();
    expect(screen.getByText(/Enter your password\./)).toBeInTheDocument();

    // 401
    await user.type(screen.getByLabelText("Email *"), "asha@example.com");
    await user.type(screen.getByLabelText("Password *"), "wrong-password");
    await user.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Invalid email or password.");

    // 429
    await user.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Too many attempts.");

    // Network error
    await user.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Can't reach the server");

    // Success shows signed-in display name and enters Live feed.
    await user.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByRole("link", { name: "Live feed" })).toBeInTheDocument();
    expect(await screen.findByRole("heading", { name: "Latest" })).toBeInTheDocument();
    expect(screen.getAllByText(/Asha Rao, member/).length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText(/Paste a new token/)).not.toBeInTheDocument();
  });

  it("shows expired session notice when stored token is expired", async () => {
    window.sessionStorage.setItem(
      "eventripple.jwt",
      makeFakeJwt({ sub: "old@example.com", roles: ["USER"], exp: futureExp(-60) }),
    );
    renderWithDataRouter("/live");
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has expired.");
  });
});
