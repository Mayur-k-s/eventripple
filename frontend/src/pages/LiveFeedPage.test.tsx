import { act, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../App";
import { AuthProvider } from "../auth/AuthContext";
import { ApiError, NetworkError, apiClient, type FeedStreamCallbacks } from "../api/client";
import type { FeedItemResponse } from "../api/types";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";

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

function seedAdminToken() {
  const token = makeFakeJwt({ sub: "admin-user", roles: ["ADMIN"], exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);
}

function renderApp() {
  return render(
    <MemoryRouter initialEntries={["/live"]}>
      <AuthProvider>
        <App />
      </AuthProvider>
    </MemoryRouter>,
  );
}

afterEach(() => {
  vi.useRealTimers();
});

describe("LiveFeedPage", () => {
  it("shows loading state while initial fetch is pending", () => {
    seedAdminToken();
    vi.spyOn(apiClient, "getFeed").mockReturnValue(new Promise(() => {}));

    renderApp();
    expect(screen.getByRole("status", { name: "Loading events" })).toBeInTheDocument();
  });

  it("shows empty state when no events exist", async () => {
    seedAdminToken();
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 10 });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_t, cb, signal) => {
      cb.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    renderApp();
    expect(await screen.findByText("No events yet.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Refresh" })).toBeInTheDocument();
  });

  it("shows error state with non-colour label and retries when clicked", async () => {
    seedAdminToken();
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

    expect(await screen.findByText("Payment #1 received from Acme")).toBeInTheDocument();
    expect(screen.getByText("Notable")).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenCalledTimes(2);
  });

  it("shows Live once and hides header Refresh while connected", async () => {
    seedAdminToken();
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

    expect(await screen.findByText("Payment #10 received from Acme")).toBeInTheDocument();
    // "Live" status appears exactly once (not duplicated in rail/header).
    expect(await screen.findAllByText("Live")).toHaveLength(1);
    expect(screen.queryByRole("button", { name: "Refresh" })).not.toBeInTheDocument();

    act(() => {
      // Duplicate of existing item #10 must be ignored.
      streamCallbacks?.onItem(makeItem(10));
      streamCallbacks?.onItem(makeItem(11));
      streamCallbacks?.onItem(makeItem(12));
    });

    const showBtn = await screen.findByRole("button", { name: "Show 2 new events" });
    expect(screen.queryByText("Payment #11 received from Acme")).not.toBeInTheDocument();

    await user.click(showBtn);
    const row11 = screen.getByText("Payment #11 received from Acme").closest("article")!;
    const row10 = screen.getByText("Payment #10 received from Acme").closest("article")!;
    expect(row11).toHaveAttribute("data-new", "true");
    expect(row10).toHaveAttribute("data-new", "false");
    expect(screen.getByText("Payment #12 received from Acme")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /new event/i })).not.toBeInTheDocument();
  });

  it("clears the new-row tint after the fade delay", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedAdminToken();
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

    await screen.findByText("Payment #10 received from Acme");
    await screen.findAllByText("Live");
    act(() => {
      streamCallbacks?.onItem(makeItem(11));
    });
    await user.click(await screen.findByRole("button", { name: "Show 1 new event" }));

    const row11 = screen.getByText("Payment #11 received from Acme").closest("article")!;
    expect(row11).toHaveAttribute("data-new", "true");

    await act(async () => {
      await vi.advanceTimersByTimeAsync(2300);
    });
    expect(row11).toHaveAttribute("data-new", "false");
  });

  it("shows disconnected banner, header Refresh, and catches up via updates on reconnect", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedAdminToken();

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

    expect(await screen.findByText("Payment #10 received from Acme")).toBeInTheDocument();

    act(() => {
      firstReject?.(new NetworkError("dropped"));
    });

    expect(
      await screen.findByText("Connection lost. New events will appear when you reconnect."),
    ).toBeInTheDocument();
    // Refresh button appears only while disconnected.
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

    const newEventsButton = await screen.findByRole("button", { name: "Show 2 new events" });
    await user.click(newEventsButton);
    expect(screen.getByText("Payment #11 received from Acme")).toBeInTheDocument();
    expect(screen.getByText("Payment #12 received from Acme")).toBeInTheDocument();
    expect(
      screen.queryByText("Connection lost. New events will appear when you reconnect."),
    ).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Refresh" })).not.toBeInTheDocument();
  });

  it("loads older events using nextCursor", async () => {
    seedAdminToken();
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

    expect(await screen.findByText("Payment #20 received from Acme")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Load older" }));

    expect(await screen.findByText("Payment #19 received from Acme")).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenNthCalledWith(2, expect.any(String), {
      cursor: "cursor-20",
      limit: 50,
    });
    expect(screen.queryByRole("button", { name: "Load older" })).not.toBeInTheDocument();
  });

  it("returns to token screen when initial fetch gets 401", async () => {
    seedAdminToken();
    vi.spyOn(apiClient, "getFeed").mockRejectedValue(
      new ApiError(401, "UNAUTHORIZED", "Authentication required"),
    );

    renderApp();
    expect(await screen.findByRole("heading", { name: "Paste your access token" })).toBeInTheDocument();
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });

  it("uses plain wording with no developer terms or middle dots in UI chrome", async () => {
    seedAdminToken();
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
    await screen.findByText("Payment #1 received from Acme");
    const text = document.body.textContent ?? "";
    expect(text).not.toMatch(/\bSSE\b/i);
    expect(text).not.toMatch(/watermark/i);
    expect(text).not.toContain("/api/");
    expect(text).not.toContain("·");
  });

  it("groups rows by local day and omits repeated person/ID from details", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date(2026, 11, 28, 15, 0, 0));
    seedAdminToken();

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

    expect(await screen.findByRole("heading", { level: 2, name: "Today" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "Yesterday" })).toBeInTheDocument();

    // Item 1 lacks Asha so keeps Asha underneath without middle dots; source sits in its own column.
    const row1 = screen.getByText("Invoice INV-1 updated").closest("article")!;
    expect(within(row1).getByText("Asha")).toBeInTheDocument();
    expect(row1).not.toHaveTextContent("·");

    // Item 2 already contains both Asha and INV-2 in the title.
    const row2 = screen.getByText("Asha created invoice INV-2").closest("article")!;
    expect(within(row2).queryByText("Asha")).not.toBeInTheDocument();
    expect(within(row2).queryByText("INV-2")).not.toBeInTheDocument();

    // Live item stays in the single Today group.
    act(() => {
      streamCallbacks?.onItem(
        makeItem(5, { occurredAt: todayLive, renderedText: "Asha paid INV-5", subject: "INV-5" }),
      );
    });
    await user.click(await screen.findByRole("button", { name: "Show 1 new event" }));
    expect(screen.getAllByRole("heading", { level: 2, name: "Today" })).toHaveLength(1);

    // Load older merges into Yesterday and adds previous-year heading.
    await user.click(screen.getByRole("button", { name: "Load older" }));
    expect(await screen.findByRole("heading", { level: 2, name: "Wed, 31 Dec 2025" })).toBeInTheDocument();
    expect(screen.getAllByRole("heading", { level: 2, name: "Yesterday" })).toHaveLength(1);
  });

  it("updates Today and Yesterday headings automatically at local midnight", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date(2026, 11, 28, 23, 59, 55));
    seedAdminToken();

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

    expect(await screen.findByRole("heading", { level: 2, name: "Today" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "Yesterday" })).toBeInTheDocument();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(6000);
    });

    expect(screen.queryByRole("heading", { level: 2, name: "Today" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "Yesterday" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "Sun, 27 Dec" })).toBeInTheDocument();
  });
});
