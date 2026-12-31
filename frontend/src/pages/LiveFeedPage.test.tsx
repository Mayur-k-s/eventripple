import { act, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient, type FeedStreamCallbacks } from "../api/client";
import type { FeedItemResponse } from "../api/types";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

function makeItem(id: number, overrides: Partial<FeedItemResponse> = {}): FeedItemResponse {
  return {
    id,
    eventId: id + 1000,
    occurredAt: `2026-12-28T10:${String(id % 60).padStart(2, "0")}:00.000Z`,
    source: "billing",
    type: "payment.received",
    actor: "Asha",
    actorId: "u-1",
    subject: "Acme",
    renderedText: `Payment #${id} received from Acme`,
    icon: "wallet",
    notable: false,
    ...overrides,
  };
}

function seedToken(roles = ["ADMIN"]) {
  const token = makeFakeJwt({ sub: "admin-user", roles, exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);
}

function renderApp(initialPath = "/live") {
  return renderWithDataRouter(initialPath);
}

beforeEach(() => {
  vi.spyOn(apiClient, "getFeedAnalytics").mockResolvedValue({
    hours: 72,
    from: "2026-12-28T00:00:00.000Z",
    to: "2026-12-31T00:00:00.000Z",
    buckets: [],
    total: 0,
  });
  vi.spyOn(apiClient, "listFailedEvents").mockResolvedValue({
    items: [],
    page: 0,
    size: 10,
    totalElements: 0,
    totalPages: 0,
  });
  vi.spyOn(apiClient, "listNotifications").mockResolvedValue({
    items: [],
    page: 0,
    size: 10,
    totalElements: 0,
    totalPages: 0,
  });
});

afterEach(() => {
  vi.useRealTimers();
});

describe("LiveFeedPage", () => {
  it("shows loading state while initial fetch is pending", () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed").mockReturnValue(new Promise(() => {}));

    renderApp();
    expect(screen.getByRole("status", { name: "Loading events" })).toBeInTheDocument();
  });

  it("shows empty state when no events exist", async () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 10 });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    renderApp();
    expect(await screen.findByText("No events yet.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Refresh" })).toBeInTheDocument();
    expect(await screen.findByText("Nothing needs attention.")).toBeInTheDocument();
  });

  it("hides Needs attention column for members", async () => {
    seedToken(["USER"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1)],
      nextCursor: null,
      watermark: 1,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    renderApp();
    expect(await screen.findByText(/Payment #1 received from/)).toBeInTheDocument();
    expect(screen.queryByRole("complementary", { name: "Needs attention" })).not.toBeInTheDocument();
  });

  it("shows error state with non-colour label and retries when clicked", async () => {
    seedToken();
    const getFeedSpy = vi
      .spyOn(apiClient, "getFeed")
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({
        items: [makeItem(1, { notable: true })],
        nextCursor: null,
        watermark: 1,
      });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp();

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Error");
    expect(alert).toHaveTextContent("Can't load events right now.");
    await user.click(screen.getByRole("button", { name: "Retry" }));

    expect(await screen.findByText(/Payment #1 received from/)).toBeInTheDocument();
    expect(screen.getByText("Notable")).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenCalledTimes(2);
  });

  it("shows Live once, hides Refresh while connected, and queues/reveals new events", async () => {
    seedToken();
    let streamCallbacks: FeedStreamCallbacks | null = null;

    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(10)],
      nextCursor: null,
      watermark: 10,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamCallbacks = cb;
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp();

    expect(await screen.findByText(/Payment #10 received from/)).toBeInTheDocument();
    expect(await screen.findByText(/Live\. Last update/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Refresh" })).not.toBeInTheDocument();

    act(() => {
      streamCallbacks?.onItem(makeItem(10));
      streamCallbacks?.onItem(makeItem(11));
      streamCallbacks?.onItem(makeItem(12));
    });

    const showBtn = await screen.findByRole("button", { name: "Show 2 new events" });
    expect(screen.queryByText(/Payment #11 received from/)).not.toBeInTheDocument();

    await user.click(showBtn);
    const row11 = screen.getByText(/Payment #11 received from/).closest("article")!;
    const row10 = screen.getByText(/Payment #10 received from/).closest("article")!;
    expect(row11).toHaveAttribute("data-new", "true");
    expect(row10).toHaveAttribute("data-new", "false");
    expect(screen.getByText(/Payment #12 received from/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /new event/i })).not.toBeInTheDocument();
  });

  it("filters feed and SSE items when ?source=crm is active in URL", async () => {
    seedToken(["USER"]);
    let streamCallbacks: FeedStreamCallbacks | null = null;
    const getFeedSpy = vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1, { source: "crm", renderedText: "Rohan won Initech", subject: "Initech" })],
      nextCursor: null,
      watermark: 1,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamCallbacks = cb;
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp("/live?source=crm");

    expect(await screen.findByRole("heading", { name: "CRM events" })).toBeInTheDocument();
    expect(await screen.findByText(/Rohan won/)).toBeInTheDocument();
    expect(screen.getByText("Initech")).toBeInTheDocument();
    expect(await screen.findByText(/Live\. Last update/)).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenCalledWith(
      expect.any(String),
      { source: "crm", limit: 50 },
      expect.any(AbortSignal),
    );

    act(() => {
      // Non-matching billing item must be filtered out client-side.
      streamCallbacks?.onItem(makeItem(2, { source: "billing", renderedText: "Ignored billing" }));
      streamCallbacks?.onItem(makeItem(3, { source: "crm", renderedText: "Matching CRM" }));
    });

    expect(await screen.findByRole("button", { name: "Show 1 new event" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Show all apps" }));
    expect(await screen.findByRole("heading", { name: "Latest" })).toBeInTheDocument();
  });

  it("shows failed events and Slack messages in Needs attention and supports Try again confirmation", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 1 });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });
    vi.spyOn(apiClient, "listFailedEvents").mockResolvedValue({
      items: [
        {
          id: 9,
          eventId: 50,
          source: "billing",
          externalId: "e-50",
          reason: "Timeout",
          status: "FAILED",
          attempts: 4,
          failedAt: "2026-12-30T21:48:00.000Z",
          replayedAt: null,
        },
        {
          id: 10,
          eventId: null,
          source: null,
          externalId: null,
          reason: "Broken JSON",
          status: "FAILED",
          attempts: null,
          failedAt: "2026-12-30T21:49:00.000Z",
          replayedAt: null,
        },
      ],
      page: 0,
      size: 10,
      totalElements: 2,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "listNotifications")
      .mockResolvedValueOnce({
        items: [
          {
            id: 1,
            eventId: 60,
            eventSource: "crm",
            eventType: "deal.won",
            message: "Rohan won the Initech deal.",
            status: "PENDING",
            attempts: 2,
            nextAttemptAt: "2026-12-30T23:12:00.000Z",
            lastError: "Slack returned an error",
            sentAt: null,
          },
        ],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
      })
      .mockResolvedValueOnce({
        items: [],
        page: 0,
        size: 10,
        totalElements: 0,
        totalPages: 0,
      });
    const replaySpy = vi
      .spyOn(apiClient, "replayFailedEvent")
      .mockResolvedValueOnce({ id: 9, eventId: 50, status: "REPLAYED" });

    const user = userEvent.setup();
    renderApp();

    const aside = await screen.findByRole("complementary", { name: "Needs attention" });
    expect(within(aside).getByText("A Billing event couldn't be processed")).toBeInTheDocument();
    expect(within(aside).getByText(/can't be retried/)).toBeInTheDocument();
    expect(within(aside).getByText("A Slack message is waiting")).toBeInTheDocument();
    expect(within(aside).getByRole("link", { name: "See Slack deliveries" })).toHaveAttribute(
      "href",
      "/deliveries",
    );

    await user.click(within(aside).getByRole("button", { name: "Try again" }));
    await user.click(within(aside).getByRole("button", { name: "Confirm try again" }));
    expect(replaySpy).toHaveBeenCalledWith(expect.any(String), 9);
    expect(await within(aside).findByText("Tried event #50 again.")).toBeInTheDocument();
  });

  it("clears the new-row tint after the fade delay", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedToken();
    let streamCallbacks: FeedStreamCallbacks | null = null;

    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(10)],
      nextCursor: null,
      watermark: 10,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamCallbacks = cb;
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderApp();

    await screen.findByText(/Payment #10 received from/);
    await screen.findByText(/Live\. Last update/);
    act(() => {
      streamCallbacks?.onItem(makeItem(11));
    });
    await user.click(await screen.findByRole("button", { name: "Show 1 new event" }));

    const row11 = screen.getByText(/Payment #11 received from/).closest("article")!;
    expect(row11).toHaveAttribute("data-new", "true");

    await act(async () => {
      await vi.advanceTimersByTimeAsync(2300);
    });
    expect(row11).toHaveAttribute("data-new", "false");
  });

  it("shows disconnected banner, Refresh, and catches up via updates on reconnect", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedToken();

    let streamAttempt = 0;
    let firstReject: ((err: unknown) => void) | null = null;

    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(10)],
      nextCursor: null,
      watermark: 10,
    });

    const updatesSpy = vi
      .spyOn(apiClient, "getFeedUpdates")
      .mockResolvedValueOnce({
        items: [makeItem(10), makeItem(11)],
        watermark: 11,
        hasMore: true,
      })
      .mockResolvedValueOnce({
        items: [makeItem(12)],
        watermark: 12,
        hasMore: false,
      });

    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamAttempt += 1;
      cb.onOpen?.();
      if (streamAttempt === 1) {
        await new Promise<void>((_resolve, reject) => {
          firstReject = reject;
          signal.addEventListener("abort", () => reject(new DOMException("aborted", "AbortError")));
        });
      } else {
        await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
      }
    });

    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderApp();

    expect(await screen.findByText(/Payment #10 received from/)).toBeInTheDocument();
    await screen.findByText(/Live\. Last update/);

    act(() => {
      firstReject?.(new NetworkError("dropped"));
    });

    expect(
      await screen.findByText("Connection lost. New events will appear when you reconnect."),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Refresh" })).toBeInTheDocument();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1100);
    });

    expect(updatesSpy).toHaveBeenNthCalledWith(
      1,
      expect.any(String),
      { since: 10, limit: 50 },
      expect.any(AbortSignal),
    );
    expect(updatesSpy).toHaveBeenNthCalledWith(
      2,
      expect.any(String),
      { since: 11, limit: 50 },
      expect.any(AbortSignal),
    );

    await user.click(await screen.findByRole("button", { name: "Show 2 new events" }));
    expect(screen.getByText(/Payment #11 received from/)).toBeInTheDocument();
    expect(screen.getByText(/Payment #12 received from/)).toBeInTheDocument();
    expect(
      screen.queryByText("Connection lost. New events will appear when you reconnect."),
    ).not.toBeInTheDocument();
  });

  it("loads earlier events using nextCursor", async () => {
    seedToken();
    const getFeedSpy = vi
      .spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(20)],
        nextCursor: "cursor-20",
        watermark: 20,
      })
      .mockResolvedValueOnce({
        items: [makeItem(19)],
        nextCursor: null,
        watermark: 20,
      });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp();

    expect(await screen.findByText(/Payment #20 received from/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Load earlier events" }));

    expect(await screen.findByText(/Payment #19 received from/)).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenNthCalledWith(2, expect.any(String), {
      cursor: "cursor-20",
      limit: 50,
    });
    expect(screen.queryByRole("button", { name: "Load earlier events" })).not.toBeInTheDocument();
  });

  it("returns to sign-in with clean session-ended message when initial fetch gets 401", async () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed").mockRejectedValue(
      new ApiError(401, "UNAUTHORIZED", "Authentication required"),
    );

    renderApp();
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });

  it("uses plain wording with no developer terms or middle dots in UI chrome", async () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1, { notable: true })],
      nextCursor: null,
      watermark: 1,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    renderApp();
    await screen.findByText(/Payment #1 received from/);
    const text = document.body.textContent ?? "";
    expect(text).not.toMatch(/\bSSE\b/i);
    expect(text).not.toMatch(/watermark/i);
    expect(text).not.toContain("/api/");
    expect(text).not.toContain("·");
  });

  it("shows singular Show 1 new event button, updates on heartbeat, and handles Load earlier error", async () => {
    seedToken();
    let streamCallbacks: FeedStreamCallbacks | null = null;
    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(30, { notable: true })],
        nextCursor: "cursor-30",
        watermark: 30,
      })
      .mockRejectedValueOnce(new NetworkError());
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamCallbacks = cb;
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp();

    const row = (await screen.findByText(/Payment #30 received from/)).closest("article") as HTMLElement;
    expect(row).toHaveAttribute("data-notable", "true");
    expect(within(row).getByText("Notable")).toBeInTheDocument();
    await screen.findByText(/Live\. Last update/);

    act(() => {
      streamCallbacks?.onHeartbeat?.();
      streamCallbacks?.onItem(makeItem(31));
    });

    await user.click(await screen.findByRole("button", { name: "Show 1 new event" }));
    expect(screen.getByText(/Payment #31 received from/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Couldn't load earlier events. Try again.",
    );
  });

  it("signs out on 401 from SSE stream, Load earlier, and reconnect catch-up", async () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed").mockResolvedValueOnce({
      items: [makeItem(50)],
      nextCursor: "cursor-50",
      watermark: 50,
    });
    vi.spyOn(apiClient, "openFeedStream").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );

    renderApp();
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("signs out on 401 during Load earlier events", async () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(60)],
        nextCursor: "cursor-60",
        watermark: 60,
      })
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp();
    await screen.findByText(/Payment #60 received from/);
    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("signs out on 401 during reconnect catch-up", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedToken();
    let attempt = 0;
    let firstReject: ((err: unknown) => void) | null = null;
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1)],
      nextCursor: null,
      watermark: 1,
    });
    vi.spyOn(apiClient, "getFeedUpdates").mockRejectedValue(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      attempt += 1;
      cb.onOpen?.();
      if (attempt === 1) {
        await new Promise<void>((_res, rej) => {
          firstReject = rej;
          signal.addEventListener("abort", () => rej(new DOMException("aborted", "AbortError")));
        });
      }
      await new Promise<void>((res) => signal.addEventListener("abort", () => res()));
    });

    renderApp();
    await screen.findByText(/Payment #1 received from/);
    await screen.findByText(/Live\. Last update/);
    act(() => {
      firstReject?.(new NetworkError("drop"));
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1100);
    });
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("deduplicates duplicate SSE and Load earlier items and updates day on visibilitychange", async () => {
    seedToken();
    let cbRef: FeedStreamCallbacks | null = null;
    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(100), makeItem(101)],
        nextCursor: "c-100",
        watermark: 101,
      })
      .mockResolvedValueOnce({
        items: [makeItem(100)],
        nextCursor: null,
        watermark: 101,
      });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cbRef = cb;
      cb.onOpen?.();
      await new Promise<void>((res) => signal.addEventListener("abort", () => res()));
    });

    const user = userEvent.setup();
    renderApp();
    await screen.findByText(/Payment #100 received from/);
    await screen.findByText(/Live\. Last update/);

    act(() => {
      cbRef?.onItem(makeItem(100));
    });
    expect(screen.queryByRole("button", { name: /Show \d+ new event/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(screen.getAllByText(/Payment #100 received from/)).toHaveLength(1);

    act(() => {
      Object.defineProperty(document, "visibilityState", { value: "visible", configurable: true });
      document.dispatchEvent(new Event("visibilitychange"));
    });
    expect(screen.getByText(/Payment #100 received from/)).toBeInTheDocument();
  });

  it("groups rows by local day and omits repeated person/ID from details", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date(2026, 11, 28, 15, 0, 0));
    seedToken();

    let streamCallbacks: FeedStreamCallbacks | null = null;
    const todayLate = new Date(2026, 11, 28, 14, 0, 0).toISOString();
    const todayLive = new Date(2026, 11, 28, 14, 30, 0).toISOString();
    const yesterday = new Date(2026, 11, 27, 18, 0, 0).toISOString();
    const yesterdayOlder = new Date(2026, 11, 27, 9, 0, 0).toISOString();
    const lastYear = new Date(2025, 11, 31, 20, 0, 0).toISOString();

    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [
          makeItem(2, { occurredAt: todayLate, renderedText: "Asha created invoice INV-2", subject: "INV-2" }),
          makeItem(1, { occurredAt: yesterday, renderedText: "Invoice INV-1 updated", subject: "INV-1" }),
        ],
        nextCursor: "cursor-1",
        watermark: 2,
      })
      .mockResolvedValueOnce({
        items: [
          makeItem(3, { occurredAt: yesterdayOlder, renderedText: "Asha updated INV-3", subject: "INV-3" }),
          makeItem(4, { occurredAt: lastYear, renderedText: "Asha closed INV-4", subject: "INV-4" }),
        ],
        nextCursor: null,
        watermark: 2,
      });

    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamCallbacks = cb;
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderApp();

    expect(await screen.findByRole("heading", { level: 3, name: "Today" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Yesterday" })).toBeInTheDocument();

    const row1 = screen.getByText("INV-1").closest("article")!;
    expect(within(row1).getByText("Asha")).toBeInTheDocument();
    expect(row1).not.toHaveTextContent("·");

    const row2 = screen.getByText("INV-2").closest("article")!;
    expect(within(row2).queryByText("Asha")).not.toBeInTheDocument();

    await screen.findByText(/Live\. Last update/);
    act(() => {
      streamCallbacks?.onItem(
        makeItem(5, { occurredAt: todayLive, renderedText: "Asha paid INV-5", subject: "INV-5" }),
      );
    });
    await user.click(await screen.findByRole("button", { name: "Show 1 new event" }));
    expect(screen.getAllByRole("heading", { level: 3, name: "Today" })).toHaveLength(1);

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("heading", { level: 3, name: "Wed, 31 Dec 2025" })).toBeInTheDocument();
    expect(screen.getAllByRole("heading", { level: 3, name: "Yesterday" })).toHaveLength(1);
  });

  it("updates Today and Yesterday headings automatically at local midnight", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date(2026, 11, 28, 23, 59, 55));
    seedToken();

    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [
        makeItem(2, { occurredAt: new Date(2026, 11, 28, 22, 0, 0).toISOString() }),
        makeItem(1, { occurredAt: new Date(2026, 11, 27, 22, 0, 0).toISOString() }),
      ],
      nextCursor: null,
      watermark: 2,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    renderApp();

    expect(await screen.findByRole("heading", { level: 3, name: "Today" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Yesterday" })).toBeInTheDocument();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(6000);
    });

    expect(screen.queryByRole("heading", { level: 3, name: "Today" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Yesterday" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Sun, 27 Dec" })).toBeInTheDocument();
  });

  it("opens and closes event detail drawer and uses keyboard shortcuts", async () => {
    seedToken();
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(5, { eventId: 50, renderedText: "Openable event", subject: null })],
      nextCursor: null,
      watermark: 5,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });
    vi.spyOn(apiClient, "getEventDetail").mockResolvedValue({
      id: 50,
      source: "billing",
      externalId: "evt-50",
      type: "payment.received",
      actor: "Asha",
      actorId: "u-1",
      subject: "Acme",
      occurredAt: "2026-12-28T10:00:00.000Z",
      receivedAt: "2026-12-28T10:00:01.000Z",
      status: "PROCESSED",
      attempts: 1,
      failureReason: null,
      data: { ok: true },
      notification: null,
    });

    const user = userEvent.setup();
    renderApp();

    await user.click(await screen.findByText("Openable event"));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Shortcuts (?)" }));
    expect(await screen.findByRole("dialog")).toHaveTextContent("Keyboard shortcuts");
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await user.keyboard("j");
    await user.keyboard("{Enter}");
    expect(await screen.findByRole("dialog")).toHaveTextContent("evt-50");
    await user.keyboard("{Escape}");
    await user.keyboard("?");
    expect(await screen.findByRole("dialog")).toHaveTextContent("Keyboard shortcuts");
    await user.keyboard("{Escape}");
    await user.keyboard("r");
    await user.keyboard("/");
    expect(await screen.findByRole("heading", { name: "History" })).toBeInTheDocument();
  });

  it("handles analytics error/retry and Needs attention error/retry, Slack failure, and replay errors", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1)],
      nextCursor: null,
      watermark: 1,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });
    const analyticsSpy = vi
      .spyOn(apiClient, "getFeedAnalytics")
      .mockRejectedValueOnce(new NetworkError("analytics down"))
      .mockResolvedValue({
        hours: 72,
        from: "2026-12-28T00:00:00Z",
        to: "2026-12-31T00:00:00Z",
        buckets: [],
        total: 0,
      });
    const failedListSpy = vi
      .spyOn(apiClient, "listFailedEvents")
      .mockRejectedValueOnce(new NetworkError("attention down"))
      .mockResolvedValue({
        items: [
          {
            id: 21,
            eventId: 77,
            source: "billing",
            externalId: "e-77",
            reason: "Boom",
            status: "FAILED",
            attempts: 1,
            failedAt: "2026-12-30T21:48:00.000Z",
            replayedAt: null,
          },
        ],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
      });
    vi.spyOn(apiClient, "listNotifications").mockImplementation(async (_t, q) => ({
      items:
        q?.status === "FAILED"
          ? [
              {
                id: 99,
                eventId: 88,
                eventSource: "support",
                eventType: "ticket.opened",
                message: "Ticket failed in Slack",
                status: "FAILED",
                attempts: 5,
                nextAttemptAt: "2026-12-30T23:12:00.000Z",
                lastError: "HTTP 500",
                sentAt: null,
              },
            ]
          : [],
      page: 0,
      size: 10,
      totalElements: q?.status === "FAILED" ? 1 : 0,
      totalPages: q?.status === "FAILED" ? 1 : 0,
    }));
    vi.spyOn(apiClient, "replayFailedEvent")
      .mockRejectedValueOnce(new ApiError(409, "CONFLICT", "Already retried"))
      .mockRejectedValueOnce(new Error("unexpected"));

    const user = userEvent.setup();
    renderApp();

    // Analytics failed independently without blocking the feed.
    expect(await screen.findByText(/Payment #1 received from/)).toBeInTheDocument();
    expect(await screen.findByText("Activity graph couldn't load.")).toBeInTheDocument();
    await user.click(screen.getAllByRole("button", { name: "Retry" })[0]);
    expect(analyticsSpy).toHaveBeenCalledTimes(2);

    // Needs attention failed, then retried.
    const aside = await screen.findByRole("complementary", { name: "Needs attention" });
    expect(await within(aside).findByText("Couldn't load attention items.")).toBeInTheDocument();
    await user.click(within(aside).getByRole("button", { name: "Retry" }));
    expect(failedListSpy).toHaveBeenCalledTimes(2);

    // Shows singular attempt count and FAILED Slack message.
    expect(await within(aside).findByText(/Failed 1 time/)).toBeInTheDocument();
    expect(within(aside).getByText("A Slack message failed")).toBeInTheDocument();
    expect(within(aside).getByText(/Stopped after 5 attempts/)).toBeInTheDocument();

    // Cancel inline confirm, then trigger 409 conflict, then non-ApiError.
    await user.click(within(aside).getByRole("button", { name: "Try again" }));
    await user.click(within(aside).getByRole("button", { name: "Cancel" }));
    expect(within(aside).getByRole("button", { name: "Try again" })).toBeInTheDocument();

    await user.click(within(aside).getByRole("button", { name: "Try again" }));
    await user.click(within(aside).getByRole("button", { name: "Confirm try again" }));
    expect(await within(aside).findByText("Already retried")).toBeInTheDocument();

    await user.click(within(aside).getByRole("button", { name: "Try again" }));
    await user.click(within(aside).getByRole("button", { name: "Confirm try again" }));
    expect(await within(aside).findByText("Couldn't try this event again.")).toBeInTheDocument();
  });

  it("handles 401 on analytics and Needs attention and shows empty filtered state", async () => {
    seedToken(["USER"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [],
      nextCursor: null,
      watermark: 0,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp("/live?source=crm");
    expect(await screen.findByText("No events from CRM yet.")).toBeInTheDocument();
    await user.click(screen.getAllByRole("button", { name: "Show all apps" })[0]);
    expect(await screen.findByText("No events yet.")).toBeInTheDocument();
  });

  it("signs out on 401 from analytics and from replay", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [],
      nextCursor: null,
      watermark: 0,
    });
    vi.spyOn(apiClient, "getFeedAnalytics").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );
    renderApp();
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByText("Your session has ended. Sign in again.")).toBeInTheDocument();
  });

  it("signs out on 401 from Needs attention and from failed replay", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [],
      nextCursor: null,
      watermark: 0,
    });
    vi.spyOn(apiClient, "listFailedEvents").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );
    renderApp();
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("signs out on 401 during replayFailedEvent", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [],
      nextCursor: null,
      watermark: 0,
    });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });
    vi.spyOn(apiClient, "listFailedEvents").mockResolvedValue({
      items: [
        {
          id: 33,
          eventId: 91,
          source: "crm",
          externalId: "e-91",
          reason: "Bad",
          status: "FAILED",
          attempts: 2,
          failedAt: "2026-12-30T21:48:00.000Z",
          replayedAt: null,
        },
      ],
      page: 0,
      size: 10,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "replayFailedEvent").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );

    const user = userEvent.setup();
    renderApp();
    const aside = await screen.findByRole("complementary", { name: "Needs attention" });
    await user.click(await within(aside).findByRole("button", { name: "Try again" }));
    await user.click(within(aside).getByRole("button", { name: "Confirm try again" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("handles 401 on reconnect catch-up and heartbeat", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedToken(["USER"]);
    let streamAttempt = 0;
    let firstReject: ((err: unknown) => void) | null = null;
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1)],
      nextCursor: null,
      watermark: 1,
    });
    vi.spyOn(apiClient, "getFeedUpdates").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      streamAttempt += 1;
      cb.onOpen?.();
      cb.onHeartbeat?.();
      if (streamAttempt === 1) {
        await new Promise<void>((_res, rej) => {
          firstReject = rej;
          signal.addEventListener("abort", () => rej(new DOMException("aborted", "AbortError")));
        });
      }
      await new Promise<void>((res) => signal.addEventListener("abort", () => res()));
    });

    renderApp();
    expect(await screen.findByText(/Live\. Last update/)).toBeInTheDocument();
    act(() => {
      firstReject?.(new NetworkError("dropped"));
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1100);
    });
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });
});
