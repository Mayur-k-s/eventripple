import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "./client";
import type { FeedItemResponse } from "./types";

function mockJsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

describe("apiClient", () => {
  it("sends Authorization header and never puts token in URL for getFeed", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      mockJsonResponse({ items: [], nextCursor: null, watermark: 12 }),
    );

    const result = await apiClient.getFeed("my-secret-token", { limit: 25, source: "billing" });
    expect(result.watermark).toBe(12);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(String(url)).toBe("/api/feed?source=billing&limit=25");
    expect(String(url)).not.toContain("my-secret-token");
    expect((init?.headers as Record<string, string>).Authorization).toBe(
      "Bearer my-secret-token",
    );
  });

  it("parses standard backend ApiError response", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      mockJsonResponse(
        {
          timestamp: "2026-12-28T10:00:00Z",
          status: 401,
          code: "UNAUTHORIZED",
          message: "Authentication required",
          fieldErrors: [],
        },
        401,
      ),
    );

    await expect(apiClient.getFeed("bad-token")).rejects.toMatchObject({
      name: "ApiError",
      status: 401,
      code: "UNAUTHORIZED",
      message: "Authentication required",
    });
  });

  it("throws NetworkError when fetch rejects", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("Failed to fetch"));
    await expect(apiClient.getFeed("tok")).rejects.toBeInstanceOf(NetworkError);
  });

  it("streams SSE frames using Authorization header only", async () => {
    const encoder = new TextEncoder();
    const item: FeedItemResponse = {
      id: 99,
      eventId: 500,
      occurredAt: "2026-12-28T10:00:00Z",
      source: "billing",
      type: "payment.received",
      actor: "Asha",
      actorId: "u-1",
      subject: "Acme",
      renderedText: "Payment of ₹12,000 received from Acme",
      icon: "wallet",
      notable: true,
    };

    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode(":connected\n\n"));
        controller.enqueue(
          encoder.encode(`event: feed_item\nid: 99\ndata: ${JSON.stringify(item)}\n\n`),
        );
        controller.close();
      },
    });

    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(stream, {
        status: 200,
        headers: { "Content-Type": "text/event-stream" },
      }),
    );

    const onOpen = vi.fn();
    const onHeartbeat = vi.fn();
    const onItem = vi.fn();
    const controller = new AbortController();

    await apiClient.openFeedStream("stream-token", { onOpen, onHeartbeat, onItem }, controller.signal);

    const [url, init] = fetchMock.mock.calls[0];
    expect(String(url)).toBe("/api/feed/stream");
    expect(String(url)).not.toContain("token=");
    expect((init?.headers as Record<string, string>).Authorization).toBe("Bearer stream-token");
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect(onHeartbeat).toHaveBeenCalledTimes(1);
    expect(onItem).toHaveBeenCalledWith(item);
  });

  it("throws ApiError on 503 stream response", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      mockJsonResponse(
        {
          timestamp: "2026-12-28T10:00:00Z",
          status: 503,
          code: "SERVICE_UNAVAILABLE",
          message: "Maximum SSE connections reached",
          fieldErrors: [],
        },
        503,
      ),
    );

    await expect(
      apiClient.openFeedStream("tok", { onItem: vi.fn() }, new AbortController().signal),
    ).rejects.toBeInstanceOf(ApiError);
  });

  it("calls all feed, template, and test-event endpoints with expected methods and URLs", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (_url, init) => {
      if (init?.method === "DELETE") {
        return new Response(null, { status: 204 });
      }
      return mockJsonResponse({ ok: true });
    });

    await apiClient.getFeedUpdates("tok", { since: 10, source: "billing", type: "invoice.created", limit: 20 });
    await apiClient.getFacets("tok");
    await apiClient.listTemplates("tok", 1, 25);
    await apiClient.getTemplate("tok", 7);
    await apiClient.createTemplate("tok", { eventType: "a.b", template: "hi", icon: "file", notable: false });
    await apiClient.updateTemplate("tok", 7, { eventType: "a.b", template: "hi2", icon: "file", notable: true, version: 0 });
    const delResult = await apiClient.deleteTemplate("tok", 7);
    await apiClient.previewTemplateDraft("tok", { template: "hi", notable: false, sample: { data: {} } });
    await apiClient.sendTestEvent("tok", { source: "billing", type: "a.b", occurredAt: "2026-12-28T10:00:00Z", subject: "S" });

    expect(delResult).toBeUndefined();
    expect(String(fetchMock.mock.calls[0][0])).toBe("/api/feed/updates?since=10&type=invoice.created&source=billing&limit=20");
    expect(String(fetchMock.mock.calls[1][0])).toBe("/api/feed/facets");
    expect(String(fetchMock.mock.calls[2][0])).toBe("/api/feed-templates?page=1&size=25");
    expect(String(fetchMock.mock.calls[3][0])).toBe("/api/feed-templates/7");
    expect(fetchMock.mock.calls[4][1]?.method).toBe("POST");
    expect(fetchMock.mock.calls[5][1]?.method).toBe("PUT");
    expect(fetchMock.mock.calls[6][1]?.method).toBe("DELETE");
    expect(String(fetchMock.mock.calls[7][0])).toBe("/api/feed-templates/preview");
    expect(String(fetchMock.mock.calls[8][0])).toBe("/api/events/test");
  });

  it("handles non-JSON error responses, AbortError, missing stream body, and malformed SSE JSON", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(new Response("Gateway timeout", { status: 502 }));
    await expect(apiClient.getFeed("tok")).rejects.toMatchObject({ status: 502, code: "REQUEST_FAILED" });

    const abortErr = new DOMException("aborted", "AbortError");
    vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(abortErr);
    await expect(apiClient.getFeed("tok")).rejects.toBe(abortErr);

    vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new TypeError("offline"));
    await expect(apiClient.openFeedStream("tok", { onItem: vi.fn() }, new AbortController().signal)).rejects.toBeInstanceOf(NetworkError);

    vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(abortErr);
    await expect(apiClient.openFeedStream("tok", { onItem: vi.fn() }, new AbortController().signal)).rejects.toBe(abortErr);

    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(new Response(null, { status: 200 }));
    await expect(apiClient.openFeedStream("tok", { onItem: vi.fn() }, new AbortController().signal)).rejects.toBeInstanceOf(NetworkError);

    const enc = new TextEncoder();
    const badStream = new ReadableStream<Uint8Array>({
      start(c) {
        c.enqueue(enc.encode("event: feed_item\ndata: {not-json}\n\n"));
        c.close();
      },
    });
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(new Response(badStream, { status: 200 }));
    const onItem = vi.fn();
    await apiClient.openFeedStream("tok", { onItem }, new AbortController().signal);
    expect(onItem).not.toHaveBeenCalled();

    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      mockJsonResponse({ extra: true }, 422),
    );
    await expect(apiClient.getFeed("tok")).rejects.toMatchObject({
      status: 422,
      code: "REQUEST_FAILED",
      message: "Request failed (422)",
      fieldErrors: [],
    });

    const spy = vi.spyOn(globalThis, "fetch");
    spy.mockClear();
    spy.mockResolvedValueOnce(
      mockJsonResponse({ items: [], watermark: 0, hasMore: false }),
    );
    await apiClient.getFeedUpdates("tok", { since: 0 });
    expect(String(spy.mock.calls[0][0])).toBe("/api/feed/updates?since=0&limit=50");

    spy.mockClear();
    spy.mockResolvedValueOnce(mockJsonResponse({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }));
    await apiClient.listFailedEvents("tok", { status: "FAILED", page: 1, size: 10 });
    expect(String(spy.mock.calls[0][0])).toBe("/api/failed-events?status=FAILED&page=1&size=10");

    spy.mockClear();
    spy.mockResolvedValueOnce(mockJsonResponse({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }));
    await apiClient.listFailedEvents("tok");
    expect(String(spy.mock.calls[0][0])).toBe("/api/failed-events?page=0&size=20");

    spy.mockClear();
    spy.mockResolvedValueOnce(mockJsonResponse({ id: 5, eventId: 42, status: "REPLAYED" }, 202));
    const replayed = await apiClient.replayFailedEvent("tok", 5);
    expect(String(spy.mock.calls[0][0])).toBe("/api/failed-events/5/replay");
    expect(spy.mock.calls[0][1]?.method).toBe("POST");
    expect(replayed.status).toBe("REPLAYED");

    spy.mockClear();
    spy.mockResolvedValueOnce(mockJsonResponse({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }));
    await apiClient.listNotifications("tok", { status: "SENT", page: 1, size: 10 });
    expect(String(spy.mock.calls[0][0])).toBe("/api/notifications?status=SENT&page=1&size=10");

    spy.mockClear();
    spy.mockResolvedValueOnce(mockJsonResponse({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }));
    await apiClient.listNotifications("tok");
    expect(String(spy.mock.calls[0][0])).toBe("/api/notifications?page=0&size=20");

    spy.mockClear();
    spy.mockResolvedValueOnce(mockJsonResponse({ id: 9, source: "billing", status: "PROCESSED" }));
    const detail = await apiClient.getEventDetail("tok", 9);
    expect(String(spy.mock.calls[0][0])).toBe("/api/events/9");
    expect(detail.id).toBe(9);

    spy.mockClear();
    spy.mockResolvedValueOnce(
      mockJsonResponse({ hours: 72, from: "a", to: "b", buckets: [], total: 0 }),
    );
    await apiClient.getFeedAnalytics("tok", 24, undefined, 330);
    expect(String(spy.mock.calls[0][0])).toBe("/api/feed/analytics?hours=24&offsetMinutes=330");

    spy.mockClear();
    spy.mockResolvedValueOnce(
      mockJsonResponse({ hours: 72, from: "a", to: "b", buckets: [], total: 0 }),
    );
    await apiClient.getFeedAnalytics("tok");
    expect(String(spy.mock.calls[0][0])).toBe(
      `/api/feed/analytics?hours=72&offsetMinutes=${-new Date().getTimezoneOffset()}`,
    );

    spy.mockClear();
    spy.mockResolvedValueOnce(
      mockJsonResponse({
        accessToken: "jwt",
        expiresAt: "2026-12-29T11:00:00Z",
        user: { id: 1, email: "a@b.com", displayName: "A", role: "USER" },
      }),
    );
    await apiClient.login({ email: "a@b.com", password: "password123" });
    expect(String(spy.mock.calls[0][0])).toBe("/api/auth/login");
    expect(new Headers(spy.mock.calls[0][1]?.headers).get("Authorization")).toBeNull();

    spy.mockClear();
    spy.mockResolvedValueOnce(
      mockJsonResponse({
        accessToken: "jwt",
        expiresAt: "2026-12-29T11:00:00Z",
        user: { id: 1, email: "a@b.com", displayName: "A", role: "USER" },
      }, 201),
    );
    await apiClient.register({ email: "a@b.com", displayName: "A", password: "password123" });
    expect(String(spy.mock.calls[0][0])).toBe("/api/auth/register");
    expect(new Headers(spy.mock.calls[0][1]?.headers).get("Authorization")).toBeNull();
  });
});
