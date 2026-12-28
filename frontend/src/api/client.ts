import { createSseParser } from "./sse";
import type {
  ApiErrorBody,
  FeedFacetsResponse,
  FeedFilterParams,
  FeedItemResponse,
  FeedPageResponse,
  FeedUpdatesParams,
  FeedUpdatesResponse,
} from "./types";

const API_BASE = (import.meta.env.VITE_API_BASE_URL ?? "").replace(/\/$/, "");

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors: { field: string; message: string }[];

  constructor(
    status: number,
    code: string,
    message: string,
    fieldErrors: { field: string; message: string }[] = [],
  ) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export class NetworkError extends Error {
  constructor(message = "Can't reach the server.") {
    super(message);
    this.name = "NetworkError";
  }
}

function buildUrl(path: string, params?: Record<string, string | number | undefined>): string {
  const query = new URLSearchParams();
  if (params) {
    for (const [key, value] of Object.entries(params)) {
      if (value !== undefined && value !== "") {
        query.set(key, String(value));
      }
    }
  }
  const qs = query.toString();
  return `${API_BASE}${path}${qs ? `?${qs}` : ""}`;
}

async function parseErrorResponse(response: Response): Promise<ApiError> {
  try {
    const body = (await response.json()) as Partial<ApiErrorBody>;
    return new ApiError(
      body.status ?? response.status,
      body.code ?? "REQUEST_FAILED",
      body.message ?? `Request failed (${response.status})`,
      Array.isArray(body.fieldErrors) ? body.fieldErrors : [],
    );
  } catch {
    return new ApiError(response.status, "REQUEST_FAILED", `Request failed (${response.status})`);
  }
}

async function requestJson<T>(
  token: string,
  path: string,
  params?: Record<string, string | number | undefined>,
  signal?: AbortSignal,
): Promise<T> {
  let response: Response;
  try {
    response = await fetch(buildUrl(path, params), {
      method: "GET",
      headers: {
        Authorization: `Bearer ${token}`,
        Accept: "application/json",
      },
      signal,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === "AbortError") {
      throw err;
    }
    throw new NetworkError();
  }

  if (!response.ok) {
    throw await parseErrorResponse(response);
  }

  return (await response.json()) as T;
}

export interface FeedStreamCallbacks {
  onOpen?: () => void;
  onItem: (item: FeedItemResponse) => void;
  onHeartbeat?: () => void;
}

export const apiClient = {
  getFeed(
    token: string,
    params: FeedFilterParams = {},
    signal?: AbortSignal,
  ): Promise<FeedPageResponse> {
    return requestJson<FeedPageResponse>(
      token,
      "/api/feed",
      {
        type: params.type,
        source: params.source,
        actorId: params.actorId,
        actor: params.actor,
        from: params.from,
        to: params.to,
        cursor: params.cursor,
        limit: params.limit ?? 50,
      },
      signal,
    );
  },

  getFeedUpdates(
    token: string,
    params: FeedUpdatesParams,
    signal?: AbortSignal,
  ): Promise<FeedUpdatesResponse> {
    return requestJson<FeedUpdatesResponse>(
      token,
      "/api/feed/updates",
      {
        since: params.since,
        type: params.type,
        source: params.source,
        actorId: params.actorId,
        actor: params.actor,
        from: params.from,
        to: params.to,
        limit: params.limit ?? 50,
      },
      signal,
    );
  },

  getFacets(token: string, signal?: AbortSignal): Promise<FeedFacetsResponse> {
    return requestJson<FeedFacetsResponse>(token, "/api/feed/facets", undefined, signal);
  },

  /**
   * Opens the live feed stream using fetch() so the JWT is sent strictly in the
   * Authorization header (the backend rejects token query parameters).
   */
  async openFeedStream(
    token: string,
    callbacks: FeedStreamCallbacks,
    signal: AbortSignal,
  ): Promise<void> {
    let response: Response;
    try {
      response = await fetch(buildUrl("/api/feed/stream"), {
        method: "GET",
        headers: {
          Authorization: `Bearer ${token}`,
          Accept: "text/event-stream",
        },
        signal,
      });
    } catch (err) {
      if (err instanceof DOMException && err.name === "AbortError") {
        throw err;
      }
      throw new NetworkError();
    }

    if (!response.ok) {
      throw await parseErrorResponse(response);
    }

    if (!response.body) {
      throw new NetworkError("Live updates stream is unavailable.");
    }

    callbacks.onOpen?.();

    const reader = response.body.getReader();
    const decoder = new TextDecoder("utf-8");
    const parser = createSseParser((frame) => {
      if (frame.event === "comment") {
        callbacks.onHeartbeat?.();
        return;
      }
      if (frame.event === "feed_item" && frame.data) {
        try {
          const item = JSON.parse(frame.data) as FeedItemResponse;
          callbacks.onItem(item);
        } catch {
          // Ignore malformed wire payload; catch-up via /api/feed/updates recovers cleanly.
        }
      }
    });

    try {
      while (!signal.aborted) {
        const { done, value } = await reader.read();
        if (done) {
          break;
        }
        parser.push(decoder.decode(value, { stream: true }));
      }
      parser.push(decoder.decode());
      parser.finish();
    } finally {
      reader.releaseLock();
    }
  },
};
