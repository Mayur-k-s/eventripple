export interface FieldErrorDetail {
  field: string;
  message: string;
}

export interface ApiErrorBody {
  timestamp: string;
  status: number;
  code: string;
  message: string;
  fieldErrors: FieldErrorDetail[];
}

export interface FeedItemResponse {
  id: number;
  eventId: number;
  occurredAt: string;
  source: string;
  type: string;
  actor: string | null;
  actorId: string | null;
  subject: string | null;
  renderedText: string;
  icon: string | null;
  notable: boolean;
}

export interface FeedPageResponse {
  items: FeedItemResponse[];
  nextCursor: string | null;
  watermark: number;
}

export interface FeedUpdatesResponse {
  items: FeedItemResponse[];
  watermark: number;
  hasMore: boolean;
}

export interface FacetActorResponse {
  kind: "actor" | "actor_id" | string;
  value: string;
  label: string | null;
}

export interface FeedFacetsResponse {
  types: string[];
  sources: string[];
  actors: FacetActorResponse[];
}

export interface FeedFilterParams {
  type?: string;
  source?: string;
  actorId?: string;
  actor?: string;
  from?: string;
  to?: string;
  cursor?: string;
  limit?: number;
}

export interface FeedUpdatesParams {
  since: number;
  type?: string;
  source?: string;
  actorId?: string;
  actor?: string;
  from?: string;
  to?: string;
  limit?: number;
}

export interface SseFrame {
  event: string;
  id: string | null;
  data: string | null;
  comment: string | null;
}
