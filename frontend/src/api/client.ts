import { createSseParser } from "./sse";
import type {
  ApiErrorBody,
  AuthResponse,
  EventAcceptedResponse,
  EventDetailResponse,
  EventRequest,
  FailedEventResponse,
  FailedEventStatus,
  FeedAnalyticsResponse,
  FeedFacetsResponse,
  FeedFilterParams,
  FeedItemResponse,
  FeedPageResponse,
  FeedTemplateRequest,
  FeedTemplateResponse,
  FeedTemplateUpdateRequest,
  FeedUpdatesParams,
  FeedUpdatesResponse,
  LoginRequest,
  NotificationResponse,
  NotificationStatus,
  PageResponse,
  RegisterRequest,
  ReplayFailedEventResponse,
  TemplateDraftPreviewRequest,
  TemplatePreviewResponse,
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

interface RequestOptions {
  method?: "GET" | "POST" | "PUT" | "DELETE";
  params?: Record<string, string | number | undefined>;
  body?: unknown;
  signal?: AbortSignal;
}

async function requestJson<T>(
  token: string | null,
  path: string,
  options: RequestOptions = {},
): Promise<T> {
  const headers: Record<string, string> = {
    Accept: "application/json",
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  let body: string | undefined;
  if (options.body !== undefined) {
    headers["Content-Type"] = "application/json";
    body = JSON.stringify(options.body);
  }

  let response: Response;
  try {
    response = await fetch(buildUrl(path, options.params), {
      method: options.method ?? "GET",
      headers,
      body,
      signal: options.signal,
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

  if (response.status === 204) {
    return undefined as T;
  }

  return (await response.json()) as T;
}

export interface FeedStreamCallbacks {
  onOpen?: () => void;
  onItem: (item: FeedItemResponse) => void;
  onHeartbeat?: () => void;
}

export const apiClient = {
  register(payload: RegisterRequest): Promise<AuthResponse> {
    return requestJson<AuthResponse>(null, "/api/auth/register", {
      method: "POST",
      body: payload,
    });
  },

  login(payload: LoginRequest): Promise<AuthResponse> {
    return requestJson<AuthResponse>(null, "/api/auth/login", {
      method: "POST",
      body: payload,
    });
  },

  getFeed(
    token: string,
    params: FeedFilterParams = {},
    signal?: AbortSignal,
  ): Promise<FeedPageResponse> {
    return requestJson<FeedPageResponse>(token, "/api/feed", {
      params: {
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
    });
  },

  getFeedUpdates(
    token: string,
    params: FeedUpdatesParams,
    signal?: AbortSignal,
  ): Promise<FeedUpdatesResponse> {
    return requestJson<FeedUpdatesResponse>(token, "/api/feed/updates", {
      params: {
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
    });
  },

  getFacets(token: string, signal?: AbortSignal): Promise<FeedFacetsResponse> {
    return requestJson<FeedFacetsResponse>(token, "/api/feed/facets", { signal });
  },

  getFeedAnalytics(
    token: string,
    hours = 72,
    signal?: AbortSignal,
    offsetMinutes?: number,
  ): Promise<FeedAnalyticsResponse> {
    const resolvedOffset =
      offsetMinutes !== undefined ? offsetMinutes : -new Date().getTimezoneOffset();
    return requestJson<FeedAnalyticsResponse>(token, "/api/feed/analytics", {
      params: { hours, offsetMinutes: resolvedOffset },
      signal,
    });
  },

  listTemplates(
    token: string,
    page = 0,
    size = 50,
    signal?: AbortSignal,
  ): Promise<PageResponse<FeedTemplateResponse>> {
    return requestJson<PageResponse<FeedTemplateResponse>>(token, "/api/feed-templates", {
      params: { page, size },
      signal,
    });
  },

  getTemplate(
    token: string,
    id: number,
    signal?: AbortSignal,
  ): Promise<FeedTemplateResponse> {
    return requestJson<FeedTemplateResponse>(token, `/api/feed-templates/${id}`, { signal });
  },

  createTemplate(
    token: string,
    payload: FeedTemplateRequest,
  ): Promise<FeedTemplateResponse> {
    return requestJson<FeedTemplateResponse>(token, "/api/feed-templates", {
      method: "POST",
      body: payload,
    });
  },

  updateTemplate(
    token: string,
    id: number,
    payload: FeedTemplateUpdateRequest,
  ): Promise<FeedTemplateResponse> {
    return requestJson<FeedTemplateResponse>(token, `/api/feed-templates/${id}`, {
      method: "PUT",
      body: payload,
    });
  },

  deleteTemplate(token: string, id: number): Promise<void> {
    return requestJson<void>(token, `/api/feed-templates/${id}`, {
      method: "DELETE",
    });
  },

  previewTemplateDraft(
    token: string,
    payload: TemplateDraftPreviewRequest,
    signal?: AbortSignal,
  ): Promise<TemplatePreviewResponse> {
    return requestJson<TemplatePreviewResponse>(token, "/api/feed-templates/preview", {
      method: "POST",
      body: payload,
      signal,
    });
  },

  sendTestEvent(
    token: string,
    payload: EventRequest,
  ): Promise<EventAcceptedResponse> {
    return requestJson<EventAcceptedResponse>(token, "/api/events/test", {
      method: "POST",
      body: payload,
    });
  },

  getEventDetail(
    token: string,
    eventId: number,
    signal?: AbortSignal,
  ): Promise<EventDetailResponse> {
    return requestJson<EventDetailResponse>(token, `/api/events/${eventId}`, {
      signal,
    });
  },

  listFailedEvents(
    token: string,
    params: { status?: FailedEventStatus; page?: number; size?: number } = {},
    signal?: AbortSignal,
  ): Promise<PageResponse<FailedEventResponse>> {
    return requestJson<PageResponse<FailedEventResponse>>(token, "/api/failed-events", {
      params: {
        status: params.status,
        page: params.page ?? 0,
        size: params.size ?? 20,
      },
      signal,
    });
  },

  replayFailedEvent(
    token: string,
    id: number,
  ): Promise<ReplayFailedEventResponse> {
    return requestJson<ReplayFailedEventResponse>(token, `/api/failed-events/${id}/replay`, {
      method: "POST",
    });
  },

  listNotifications(
    token: string,
    params: { status?: NotificationStatus; page?: number; size?: number } = {},
    signal?: AbortSignal,
  ): Promise<PageResponse<NotificationResponse>> {
    return requestJson<PageResponse<NotificationResponse>>(token, "/api/notifications", {
      params: {
        status: params.status,
        page: params.page ?? 0,
        size: params.size ?? 20,
      },
      signal,
    });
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
