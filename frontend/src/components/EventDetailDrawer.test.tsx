import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import type { EventDetailResponse, FeedItemResponse } from "../api/types";
import { AuthProvider } from "../auth/AuthContext";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { EventDetailDrawer } from "./EventDetailDrawer";

function makeItem(): FeedItemResponse {
  return {
    id: 50,
    eventId: 10,
    occurredAt: "2026-12-28T10:00:00.000Z",
    source: "billing",
    type: "payment.received",
    actor: "Asha",
    actorId: "u-1",
    subject: "Acme",
    renderedText: "Payment of ₹12,000 received from Acme",
    icon: "dollar",
    notable: true,
  };
}

function makeDetail(overrides: Partial<EventDetailResponse> = {}): EventDetailResponse {
  return {
    id: 10,
    source: "billing",
    externalId: "evt-10",
    type: "payment.received",
    actor: "Asha",
    actorId: "u-1",
    subject: "Acme",
    occurredAt: "2026-12-28T10:00:00.000Z",
    receivedAt: "2026-12-28T10:00:01.000Z",
    status: "FAILED",
    attempts: 4,
    failureReason: "Webhook timeout",
    data: { amount: 12000, currency: "INR" },
    notification: {
      status: "FAILED",
      attempts: 5,
      nextAttemptAt: "2026-12-28T10:05:00.000Z",
      sentAt: null,
      lastError: "Slack HTTP 500",
    },
    ...overrides,
  };
}

function renderDrawer(onClose = vi.fn(), roles = ["ADMIN"]) {
  window.sessionStorage.setItem(
    "eventripple.jwt",
    makeFakeJwt({ sub: "tester", roles, exp: futureExp() }),
  );
  return render(
    <MemoryRouter>
      <AuthProvider>
        <EventDetailDrawer item={makeItem()} onClose={onClose} />
      </AuthProvider>
    </MemoryRouter>,
  );
}

describe("EventDetailDrawer", () => {
  it("renders full admin detail including raw data, failure reason, and Slack error", async () => {
    vi.spyOn(apiClient, "getEventDetail").mockResolvedValueOnce(makeDetail());
    const onClose = vi.fn();
    const user = userEvent.setup();

    renderDrawer(onClose, ["ADMIN"]);
    expect(await screen.findByText("evt-10")).toBeInTheDocument();
    expect(screen.getByText("Why it failed: Webhook timeout")).toBeInTheDocument();
    expect(screen.getByText("Error: Slack HTTP 500")).toBeInTheDocument();
    expect(screen.getByText(/"amount": 12000/)).toBeInTheDocument();

    await user.keyboard("{Escape}");
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("hides raw data, failure reason, and Slack error when backend omits them for members", async () => {
    vi.spyOn(apiClient, "getEventDetail").mockResolvedValueOnce(
      makeDetail({
        actor: null,
        actorId: null,
        subject: null,
        occurredAt: "not-a-date",
        failureReason: null,
        data: null,
        notification: null,
      }),
    );

    renderDrawer(vi.fn(), ["USER"]);
    expect(await screen.findByText("No Slack message for this event.")).toBeInTheDocument();
    expect(screen.queryByText("Event data")).not.toBeInTheDocument();
    expect(screen.queryByText(/Why it failed/)).not.toBeInTheDocument();
    expect(screen.getByText("not-a-date")).toBeInTheDocument();

    // Clicking inside the dialog does not close it.
    await userEvent.click(screen.getByRole("dialog"));
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("handles error with Retry, 404, close button, and backdrop click", async () => {
    vi.spyOn(apiClient, "getEventDetail")
      .mockRejectedValueOnce(new NetworkError())
      .mockRejectedValueOnce(new ApiError(404, "NOT_FOUND", "Missing"))
      .mockResolvedValueOnce(
        makeDetail({
          receivedAt: "",
          notification: {
            status: "SENT",
            attempts: 1,
            nextAttemptAt: "2026-12-28T10:00:02.000Z",
            sentAt: "2026-12-28T10:00:02.000Z",
            lastError: null,
          },
        }),
      );

    const onClose = vi.fn();
    const user = userEvent.setup();
    renderDrawer(onClose, ["ADMIN"]);

    expect(await screen.findByText("Can't load event details right now.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("This event could not be found.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retry" }));
    const slackSection = await screen.findByRole("region", { name: "Slack delivery" });
    expect(within(slackSection).getByText("Status").nextElementSibling).toHaveTextContent("Sent");

    await user.click(screen.getByRole("button", { name: "Close event details" }));
    expect(onClose).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole("dialog").parentElement!);
    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it("handles 401 by clearing session", async () => {
    vi.spyOn(apiClient, "getEventDetail").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );
    renderDrawer(vi.fn(), ["ADMIN"]);
    expect(window.sessionStorage.getItem("eventripple.jwt")).not.toBeNull();
    await vi.waitFor(() => {
      expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
    });
  });
});
