import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import type { FeedFacetsResponse, FeedItemResponse, FeedPageResponse } from "../api/types";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

const DEFAULT_FACETS: FeedFacetsResponse = {
  types: ["invoice.created", "deal.won"],
  sources: ["billing", "crm"],
  actors: [
    { kind: "actor_id", value: "u-1", label: "Asha" },
    { kind: "actor", value: "Guest", label: "Guest" },
  ],
};

function makeItem(id: number, overrides: Partial<FeedItemResponse> = {}): FeedItemResponse {
  return {
    id,
    eventId: id + 1000,
    occurredAt: `2026-12-28T10:${String(id % 60).padStart(2, "0")}:00.000Z`,
    source: "billing",
    type: "invoice.created",
    actor: "Asha",
    actorId: "u-1",
    subject: `INV-${id}`,
    renderedText: `Asha created invoice INV-${id}`,
    icon: "receipt",
    notable: false,
    ...overrides,
  };
}

function seedMemberToken() {
  const token = makeFakeJwt({ sub: "viewer-user", roles: ["USER"], exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);
}

function renderHistory(initialPath = "/history") {
  seedMemberToken();
  return renderWithDataRouter(initialPath);
}

describe("HistoryPage", () => {
  it("shows loading state while initial fetch is pending", () => {
    vi.spyOn(apiClient, "getFacets").mockReturnValue(new Promise(() => {}));
    vi.spyOn(apiClient, "getFeed").mockReturnValue(new Promise(() => {}));

    renderHistory();
    expect(screen.getByRole("status", { name: "Loading events" })).toBeInTheDocument();
  });

  it("shows empty state when unfiltered and no matches with Clear filters when filtered", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    const getFeedSpy = vi
      .spyOn(apiClient, "getFeed")
      .mockResolvedValue({ items: [], nextCursor: null, watermark: 0 });

    const { unmount } = renderHistory("/history");
    const emptyMessage = await screen.findByText("No events yet.");
    expect(within(emptyMessage.closest("[role='status']")!).queryByRole("button", { name: "Clear filters" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeDisabled();
    unmount();

    const user = userEvent.setup();
    renderHistory("/history?source=crm");
    expect(await screen.findByText("No events match these filters.")).toBeInTheDocument();
    const clearButtons = screen.getAllByRole("button", { name: "Clear filters" });
    await user.click(clearButtons[0]);

    expect(await screen.findByText("No events yet.")).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenLastCalledWith(
      expect.any(String),
      { limit: 50 },
      expect.any(AbortSignal),
    );
  });

  it("shows error state and retries on click", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    const getFeedSpy = vi
      .spyOn(apiClient, "getFeed")
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({ items: [makeItem(1)], nextCursor: null, watermark: 1 });

    const user = userEvent.setup();
    renderHistory();

    expect(await screen.findByRole("alert")).toHaveTextContent("Can't load events right now.");
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText(/Asha created invoice/)).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenCalledTimes(2);
  });

  it("still shows feed results with a notice when facets fail", async () => {
    vi.spyOn(apiClient, "getFacets").mockRejectedValue(new NetworkError());
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(2)],
      nextCursor: null,
      watermark: 2,
    });

    renderHistory();
    expect(await screen.findByText(/Asha created invoice/)).toBeInTheDocument();
    expect(
      screen.getByText("Filter options couldn't load. You can still filter by date."),
    ).toBeInTheDocument();
  });

  it("sends actorId or actor exclusively based on chosen facet kind", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    const getFeedSpy = vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(1)],
      nextCursor: null,
      watermark: 1,
    });

    const user = userEvent.setup();
    renderHistory();
    await screen.findByText("INV-1");

    const personSelect = screen.getByLabelText("Person");
    await user.selectOptions(personSelect, "actor_id:u-1");
    expect(getFeedSpy).toHaveBeenLastCalledWith(
      expect.any(String),
      { actorId: "u-1", limit: 50 },
      expect.any(AbortSignal),
    );

    await user.selectOptions(personSelect, "actor:Guest");
    expect(getFeedSpy).toHaveBeenLastCalledWith(
      expect.any(String),
      { actor: "Guest", limit: 50 },
      expect.any(AbortSignal),
    );
    const lastParams = getFeedSpy.mock.calls.at(-1)?.[1];
    expect(lastParams?.actorId).toBeUndefined();
  });

  it("shows error and sends no request when from is after to", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    const getFeedSpy = vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [],
      nextCursor: null,
      watermark: 0,
    });

    renderHistory("/history?from=2026-12-29&to=2026-12-28");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Start date must be on or before end date.",
    );
    await screen.findByRole("option", { name: "CRM" });
    expect(getFeedSpy).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText("To"), { target: { value: "2026-12-29" } });
    expect(await screen.findByText("No events match these filters.")).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenCalledWith(
      expect.any(String),
      {
        limit: 50,
        from: new Date(2026, 11, 29, 0, 0, 0, 0).toISOString(),
        to: new Date(2026, 11, 30, 0, 0, 0, 0).toISOString(),
      },
      expect.any(AbortSignal),
    );
  });

  it("ignores stale responses when filters change quickly", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);

    let resolveFirst!: (value: FeedPageResponse) => void;
    let resolveSecond!: (value: FeedPageResponse) => void;

    vi.spyOn(apiClient, "getFeed")
      .mockImplementationOnce(
        () =>
          new Promise<FeedPageResponse>((resolve) => {
            resolveFirst = resolve;
          }),
      )
      .mockImplementationOnce(
        () =>
          new Promise<FeedPageResponse>((resolve) => {
            resolveSecond = resolve;
          }),
      );

    const user = userEvent.setup();
    renderHistory();

    await screen.findByRole("option", { name: "CRM" });
    await user.selectOptions(screen.getByLabelText("App"), "crm");

    resolveSecond({
      items: [makeItem(20, { source: "crm", renderedText: "CRM deal won", subject: null })],
      nextCursor: null,
      watermark: 20,
    });
    expect(await screen.findByText("CRM deal won")).toBeInTheDocument();

    resolveFirst({
      items: [makeItem(10, { renderedText: "Stale billing event", subject: null })],
      nextCursor: null,
      watermark: 10,
    });
    await Promise.resolve();
    expect(screen.getByText("CRM deal won")).toBeInTheDocument();
    expect(screen.queryByText("Stale billing event")).not.toBeInTheDocument();
  });

  it("keeps existing rows when Load earlier events fails and shows active filter count on toggle", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(10)],
        nextCursor: "cursor-10",
        watermark: 10,
      })
      .mockRejectedValueOnce(new NetworkError());

    const user = userEvent.setup();
    renderHistory("/history?source=billing&type=invoice.created");

    expect(await screen.findByText("INV-10")).toBeInTheDocument();
    const toggleBtn = document.querySelector('[aria-controls="history-filters-panel"]');
    expect(toggleBtn).toHaveTextContent("Filters (2)");
    expect(toggleBtn).toHaveAttribute("aria-expanded", "false");

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Couldn't load earlier events. Try again.",
    );
    expect(screen.getByText("INV-10")).toBeInTheDocument();
  });

  it("loads older page successfully, toggles mobile filter panel, and preserves custom URL filter options", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(10)],
        nextCursor: "cursor-10",
        watermark: 10,
      })
      .mockResolvedValueOnce({
        items: [makeItem(9, { renderedText: "Older event 9", subject: null })],
        nextCursor: null,
        watermark: 10,
      });

    const user = userEvent.setup();
    renderHistory("/history?actorId=u-custom&source=custom-src&type=custom.type");

    expect(await screen.findByText("INV-10")).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "u-custom" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Custom-src" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Custom type" })).toBeInTheDocument();

    const toggleBtn = document.querySelector('[aria-controls="history-filters-panel"]') as HTMLButtonElement;
    fireEvent.click(toggleBtn);
    expect(toggleBtn).toHaveAttribute("aria-expanded", "true");

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByText("Older event 9")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Load earlier events" })).not.toBeInTheDocument();
  });

  it("signs out when facets returns 401", async () => {
    vi.spyOn(apiClient, "getFacets").mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));
    vi.spyOn(apiClient, "getFeed").mockResolvedValueOnce({ items: [], nextCursor: null, watermark: 0 });
    renderHistory();
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
  });

  it("signs out when Load earlier events returns 401", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    vi.spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({ items: [makeItem(10)], nextCursor: "c-10", watermark: 10 })
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));
    const user = userEvent.setup();
    renderHistory();
    await screen.findByText("INV-10");
    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("updates Event, From, To, and Clear filters controls cleanly", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    const getFeedSpy = vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(10)],
      nextCursor: null,
      watermark: 10,
    });
    const user = userEvent.setup();
    renderHistory();
    await screen.findByRole("option", { name: "Deal won" });
    await user.selectOptions(screen.getByLabelText("Event"), "deal.won");
    fireEvent.change(screen.getByLabelText("From"), { target: { value: "2026-12-20" } });
    fireEvent.change(screen.getByLabelText("To"), { target: { value: "2026-12-28" } });
    await user.click(screen.getByRole("button", { name: "Clear filters" }));
    expect(getFeedSpy.mock.calls.length).toBeGreaterThanOrEqual(4);
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeDisabled();
  });

  it("signs out when initial filtered feed returns 401", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    vi.spyOn(apiClient, "getFeed").mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));
    renderHistory();
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("supports keyboard shortcuts j, Enter, ?, and / on History", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({
      items: [makeItem(10, { eventId: 100 })],
      nextCursor: null,
      watermark: 10,
    });
    vi.spyOn(apiClient, "getEventDetail").mockResolvedValue({
      id: 100,
      source: "billing",
      externalId: "evt-100",
      type: "invoice.created",
      actor: "Asha",
      actorId: "u-1",
      subject: "INV-10",
      occurredAt: "2026-12-28T10:00:00.000Z",
      receivedAt: "2026-12-28T10:00:01.000Z",
      status: "PROCESSED",
      attempts: 1,
      failureReason: null,
      data: null,
      notification: null,
    });

    const user = userEvent.setup();
    renderHistory();
    await screen.findByText("INV-10");

    await user.keyboard("?");
    expect(await screen.findByRole("dialog")).toHaveTextContent("Keyboard shortcuts");
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await user.keyboard("j");
    await user.keyboard("{Enter}");
    expect(await screen.findByRole("dialog")).toHaveTextContent("evt-100");
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await user.keyboard("/");
    expect(screen.getByLabelText("Person")).toHaveFocus();
  });

  it("deduplicates older events, retries errors, and signs out on 401 when loading earlier", async () => {
    vi.spyOn(apiClient, "getFacets").mockResolvedValue(DEFAULT_FACETS);
    const getFeedSpy = vi
      .spyOn(apiClient, "getFeed")
      .mockResolvedValueOnce({
        items: [makeItem(20)],
        nextCursor: "c-20",
        watermark: 20,
      })
      .mockRejectedValueOnce(new NetworkError("drop"))
      .mockResolvedValueOnce({
        items: [makeItem(20), makeItem(19)],
        nextCursor: "c-19",
        watermark: 20,
      })
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));

    const user = userEvent.setup();
    renderHistory();
    await screen.findByText("INV-20");

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Couldn't load earlier events. Try again.");

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByText("INV-19")).toBeInTheDocument();
    expect(screen.getAllByText("INV-20")).toHaveLength(1);

    await user.click(screen.getByRole("button", { name: "Load earlier events" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(getFeedSpy).toHaveBeenCalledTimes(4);
  });
});
