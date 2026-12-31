import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import type { NotificationResponse } from "../api/types";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

function seedToken(roles: string[]) {
  window.sessionStorage.setItem(
    "eventripple.jwt",
    makeFakeJwt({ sub: "admin-tester", roles, exp: futureExp() }),
  );
}

function makeDelivery(overrides: Partial<NotificationResponse> = {}): NotificationResponse {
  return {
    id: 1,
    eventId: 101,
    eventSource: "billing",
    eventType: "payment.received",
    message: "Payment of ₹12,000 received from Acme",
    status: "SENT",
    attempts: 1,
    nextAttemptAt: "2026-12-28T10:00:00.000Z",
    lastError: null,
    sentAt: "2026-12-28T10:00:01.000Z",
    ...overrides,
  };
}

describe("SlackDeliveriesPage", () => {
  it("blocks members with no-permission panel", async () => {
    seedToken(["USER"]);
    renderWithDataRouter("/deliveries");
    expect(await screen.findByRole("status")).toHaveTextContent("Only admins can view this page.");
  });

  it("shows loading, error with Retry, and empty states", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listNotifications")
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });

    const user = userEvent.setup();
    renderWithDataRouter("/deliveries");

    expect(await screen.findByText("Can't load Slack deliveries right now.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("No Slack deliveries yet.")).toBeInTheDocument();
  });

  it("lists Sent, Waiting, and Failed deliveries in a table, paginates, and filters by status", async () => {
    seedToken(["ADMIN"]);
    const spy = vi
      .spyOn(apiClient, "listNotifications")
      .mockResolvedValueOnce({
        items: [
          makeDelivery({ id: 1, eventId: 101, status: "SENT", attempts: 1 }),
          makeDelivery({
            id: 2,
            eventId: 102,
            eventSource: "crm",
            eventType: "deal.won",
            message: "Deal won Acme",
            status: "PENDING",
            attempts: 2,
            sentAt: null,
            nextAttemptAt: "not-a-date",
          }),
          makeDelivery({
            id: 3,
            eventId: 103,
            eventSource: "support",
            eventType: "ticket.opened",
            message: "Ticket TKT-101 opened",
            status: "FAILED",
            attempts: 5,
            sentAt: null,
            lastError: "Slack webhook returned HTTP 500",
          }),
        ],
        page: 0,
        size: 20,
        totalElements: 3,
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        items: [makeDelivery({ id: 20, eventId: 202, message: "Page 2 item" })],
        page: 1,
        size: 20,
        totalElements: 3,
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        items: [makeDelivery({ id: 1, eventId: 101 })],
        page: 0,
        size: 20,
        totalElements: 3,
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        items: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
      })
      .mockResolvedValueOnce({
        items: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
      });

    const user = userEvent.setup();
    renderWithDataRouter("/deliveries");

    const table = await screen.findByRole("table", { name: "Slack delivery list" });
    expect(within(table).getByText("Payment of ₹12,000 received from Acme")).toBeInTheDocument();
    expect(within(table).getByText("Sent")).toBeInTheDocument();
    expect(within(table).getByText("Waiting")).toBeInTheDocument();
    expect(within(table).getByText("Failed")).toBeInTheDocument();
    expect(within(table).getByText("Slack webhook returned HTTP 500")).toBeInTheDocument();
    expect(within(table).getByText("Next try not-a-date")).toBeInTheDocument();
    expect(within(table).getByText("5")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("Page 2 item")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("Payment of ₹12,000 received from Acme")).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText("Status"), "FAILED");
    expect(await screen.findByText("No Slack deliveries match this status.")).toBeInTheDocument();
    expect(spy).toHaveBeenLastCalledWith(
      expect.any(String),
      { status: "FAILED", page: 0, size: 20 },
      expect.any(AbortSignal),
    );
    await user.click(screen.getByRole("button", { name: "Show all" }));
    expect(await screen.findByText("No Slack deliveries yet.")).toBeInTheDocument();
  });

  it("handles 403 and 401 errors", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listNotifications")
      .mockRejectedValueOnce(new ApiError(403, "FORBIDDEN", "Denied"))
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));

    const user = userEvent.setup();
    renderWithDataRouter("/deliveries");
    expect(await screen.findByText("Only admins can view Slack deliveries.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
  });
});
