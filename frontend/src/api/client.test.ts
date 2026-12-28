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
});
