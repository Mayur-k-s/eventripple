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

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface FeedTemplateResponse {
  id: number;
  eventType: string;
  template: string;
  icon: string | null;
  notable: boolean;
  version: number;
  updatedAt: string;
}

export interface FeedTemplateRequest {
  eventType: string;
  template: string;
  icon: string | null;
  notable: boolean;
}

export interface FeedTemplateUpdateRequest extends FeedTemplateRequest {
  version: number;
}

export interface TemplatePreviewRequest {
  source?: string;
  type?: string;
  occurredAt?: string;
  actor?: string;
  actorId?: string;
  subject?: string;
  data?: Record<string, unknown> | null;
}

export interface TemplateDraftPreviewRequest {
  eventType?: string;
  template: string;
  icon?: string | null;
  notable: boolean;
  sample: TemplatePreviewRequest;
}

export interface TemplatePreviewResponse {
  text: string;
  icon: string | null;
  notable: boolean;
}

export type EventStatus = "RECEIVED" | "PROCESSED" | "FAILED";

export interface EventRequest {
  id?: string;
  source: string;
  type: string;
  occurredAt: string;
  actor?: string;
  actorId?: string;
  subject?: string;
  data?: Record<string, unknown> | null;
}

export interface EventAcceptedResponse {
  eventId: number;
  status: EventStatus;
}

export type FailedEventStatus = "FAILED" | "REPLAYED";

export interface FailedEventResponse {
  id: number;
  eventId: number | null;
  source: string | null;
  externalId: string | null;
  reason: string;
  status: FailedEventStatus;
  attempts: number | null;
  failedAt: string;
  replayedAt: string | null;
}

export interface ReplayFailedEventResponse {
  id: number;
  eventId: number;
  status: FailedEventStatus;
}

export type NotificationStatus = "PENDING" | "SENT" | "FAILED";

export interface NotificationResponse {
  id: number;
  eventId: number;
  eventSource: string;
  eventType: string;
  message: string;
  status: NotificationStatus;
  attempts: number;
  nextAttemptAt: string;
  lastError: string | null;
  sentAt: string | null;
}

export interface EventNotificationSummary {
  status: NotificationStatus;
  attempts: number;
  nextAttemptAt: string;
  sentAt: string | null;
  lastError: string | null;
}

export interface EventDetailResponse {
  id: number;
  source: string;
  externalId: string;
  type: string;
  actor: string | null;
  actorId: string | null;
  subject: string | null;
  occurredAt: string;
  receivedAt: string;
  status: EventStatus;
  attempts: number;
  failureReason: string | null;
  data: Record<string, unknown> | null;
  notification: EventNotificationSummary | null;
}

export interface FeedAnalyticsBucket {
  hour: string;
  source: string;
  count: number;
}

export interface FeedAnalyticsResponse {
  hours: number;
  from: string;
  to: string;
  buckets: FeedAnalyticsBucket[];
  total: number;
}

export interface AuthUserResponse {
  id: number;
  email: string;
  displayName: string;
  role: "ADMIN" | "USER";
}

export interface AuthResponse {
  accessToken: string;
  expiresAt: string;
  user: AuthUserResponse;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface RegisterRequest {
  email: string;
  displayName: string;
  password: string;
}
