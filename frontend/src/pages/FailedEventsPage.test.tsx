import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import type { FailedEventResponse } from "../api/types";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

function seedToken(roles: string[]) {
  window.sessionStorage.setItem(
    "eventripple.jwt",
    makeFakeJwt({ sub: "admin-tester", roles, exp: futureExp() }),
  );
}

function makeFailed(overrides: Partial<FailedEventResponse> = {}): FailedEventResponse {
  return {
    id: 1,
    eventId: 42,
    source: "billing",
    externalId: "evt-42",
    reason: "IllegalStateException: Temporary failure",
    status: "FAILED",
    attempts: 4,
    failedAt: "2026-12-28T10:00:00.000Z",
    replayedAt: null,
    ...overrides,
  };
}

describe("FailedEventsPage", () => {
  it("blocks members with no-permission panel", async () => {
    seedToken(["USER"]);
    renderWithDataRouter("/failed");
    expect(await screen.findByRole("status")).toHaveTextContent("Only admins can view this page.");
  });

  it("shows loading, empty, and error states with Retry", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listFailedEvents")
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });

    const user = userEvent.setup();
    renderWithDataRouter("/failed");

    expect(await screen.findByText("Can't load failed events right now.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("No failed events.")).toBeInTheDocument();
  });

  it("lists failed and broken events with attempts, filters by status, and replays with confirmation", async () => {
    seedToken(["ADMIN"]);
    const listSpy = vi
      .spyOn(apiClient, "listFailedEvents")
      .mockResolvedValueOnce({
        items: [
          makeFailed({ id: 1, eventId: 42, attempts: 4, status: "FAILED" }),
          makeFailed({
            id: 2,
            eventId: null,
            source: null,
            externalId: null,
            reason: "Malformed DLQ message",
            attempts: null,
          }),
          makeFailed({
            id: 3,
            eventId: 55,
            status: "REPLAYED",
            attempts: 0,
            replayedAt: "2026-12-28T11:00:00.000Z",
          }),
        ],
        page: 0,
        size: 20,
        totalElements: 3,
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        items: [makeFailed({ id: 10, eventId: 88, status: "FAILED" })],
        page: 1,
        size: 20,
        totalElements: 3,
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        items: [
          makeFailed({ id: 1, eventId: 42, attempts: 4, status: "FAILED" }),
          makeFailed({
            id: 2,
            eventId: null,
            source: null,
            externalId: null,
            reason: "Malformed DLQ message",
            attempts: null,
          }),
        ],
        page: 0,
        size: 20,
        totalElements: 3,
        totalPages: 2,
      })
      .mockResolvedValueOnce({
        items: [makeFailed({ id: 1, eventId: 42, status: "REPLAYED", attempts: 0 })],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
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

    const replaySpy = vi
      .spyOn(apiClient, "replayFailedEvent")
      .mockResolvedValueOnce({ id: 1, eventId: 42, status: "REPLAYED" });

    const user = userEvent.setup();
    renderWithDataRouter("/failed");

    expect(await screen.findByText("A Billing event (#42) couldn't be processed")).toBeInTheDocument();
    expect(screen.getByText("Attempts: 4")).toBeInTheDocument();
    expect(screen.getByText("A broken message (#2) couldn't be read")).toBeInTheDocument();
    expect(screen.getByText("Attempts: Unknown")).toBeInTheDocument();
    expect(screen.getByText(/Cannot be retried/)).toBeInTheDocument();
    expect(screen.getByText("Page 1 of 2 (3 total)")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText("A Billing event (#88) couldn't be processed")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Previous" }));
    expect(await screen.findByText("A Billing event (#42) couldn't be processed")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Cancel" }));
    expect(replaySpy).not.toHaveBeenCalled();

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByText(/Tried event #42 again/)).toBeInTheDocument();
    expect(replaySpy).toHaveBeenCalledWith(expect.any(String), 1);

    await user.selectOptions(screen.getByLabelText("Status"), "FAILED");
    expect(await screen.findByText("No failed events match this status.")).toBeInTheDocument();
    expect(listSpy).toHaveBeenLastCalledWith(
      expect.any(String),
      { status: "FAILED", page: 0, size: 20 },
      expect.any(AbortSignal),
    );
    await user.click(screen.getByRole("button", { name: "Show all" }));
    expect(await screen.findByText("No failed events.")).toBeInTheDocument();
  });

  it("handles replay 409 conflict, 403, network error, 404, invalid timestamp, and 401 sign-out", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listFailedEvents").mockResolvedValue({
      items: [makeFailed({ id: 7, eventId: 99, failedAt: "not-a-date" })],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "replayFailedEvent")
      .mockRejectedValueOnce(new ApiError(409, "CONFLICT", ""))
      .mockRejectedValueOnce(new ApiError(403, "FORBIDDEN", "Access denied"))
      .mockRejectedValueOnce(new ApiError(404, "NOT_FOUND", "Failed event not found"))
      .mockRejectedValueOnce(new NetworkError())
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));

    const user = userEvent.setup();
    renderWithDataRouter("/failed");
    await screen.findByText("A Billing event (#99) couldn't be processed");
    expect(screen.getByText("When: not-a-date")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/can't be tried again/);

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/Only admins can try failed events again/);

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/Failed event not found/);

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/Couldn't try this event again/);

    await user.click(screen.getByRole("button", { name: "Try again" }));
    await user.click(screen.getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
  });

  it("handles list 403 and 401 errors", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listFailedEvents")
      .mockRejectedValueOnce(new ApiError(403, "FORBIDDEN", "Denied"))
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));

    const user = userEvent.setup();
    renderWithDataRouter("/failed");
    expect(await screen.findByText("Only admins can view failed events.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
  });
});
