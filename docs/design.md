# Activity Feed Aggregator: design doc

Mayur K S · Project 15 · Draft of 25 Dec 2026 · Project review Mon 4 Jan

## 1. Summary and key decisions

Services send events to one API. A worker turns each event into a readable line, people browse and filter the feed, and notable events go to Slack. The design is a **modular Spring Boot monolith** with MySQL, RabbitMQ and React behind Nginx. It runs as two or more identical instances.

The hard parts are resent events, a feed that moves while people scroll, and speed at 10 lakh rows.

| Problem | Decision |
| --- | --- |
| A sender resends an event | Unique key on (source, external\_id); a resend gets 202 again and creates nothing |
| Saving and queueing can half-fail | Transactional outbox: event and outbox row commit together |
| Queue delivers twice | Idempotent consumer, unique key on the feed row |
| Scrolling while events arrive | Keyset cursor, never page numbers |
| Events arrive late or out of order | Feed ordered by occurred\_at; live updates tracked by arrival id |
| Slack is down or slow | Separate delivery table with retries; the feed never waits for Slack |
| 10 lakh rows | Composite indexes, monthly partitions, no COUNT(\*), no OFFSET |

## 2. Requirements and scope

### Required (build first)

- Receive events (202, processed in the background), with validation: source, type, occurredAt required; type is lowercase dotted segments (allowing underscores after the first letter of each part, e.g. `invoice.created`, `ticket.status_changed`).
- Templates: create, read, update, delete, preview, icon, notable switch. Missing placeholder shows “—”; unknown type shows a generic line.
- Feed: newest first, filters for type, source, actor and date range, endless history.
- Slack for notable events, behind a FeedNotifier interface, retried up to a limit, then FAILED with the reason.
- Four screens: live dashboard, template editor, emit test event, history. Each has loading, error and empty states, on phone and desktop.
- JWT on everything except /actuator/health; one global JSON error handler; DTOs in and out.
- Seed script, sample-event emitter for three services, 95% line / 90% branch coverage (JaCoCo), 85% PIT on services, E2E tests, Jenkinsfile, docker-compose, deployment plan, README, AI\_LOG.md.
- One stretch item: **k6 load test with p95**, because performance is your main concern.

### Useful extras (only after every item above works)

In this order; stop when time runs out.

1. Event detail drawer: raw JSON, processing status, Slack status.
2. Failed events screen with a retry button.
3. Shareable filter links (filters kept in the URL).
4. Slack delivery log.
5. Keyboard shortcuts for the feed.
6. Small analytics strip: events per hour by source, **built with Option B (direct indexed query on `feed_item`, no migration/rollup table)**. Measured read-only with `EXPLAIN ANALYZE` on `eventripple.feed_item` (`1,000,037` rows, `PRIMARY` range scan): trailing 24h (`18` rows → `6` buckets) **`0.109 ms`**; dense 24h (`2026-12-24`–`2026-12-25`, `10,991` rows → `72` buckets) **`78.6 ms`**; dense 7d (`2026-12-18`–`2026-12-25`, `77,291` rows → `504` buckets) **`469 ms`**.

### Volume and targets

10 lakh events over 90 days is about 11,000 a day, or 0.13 per second on average. Design for bursts of 100 per second. These are targets to verify with k6, not measured results:

| Measure | Target at 10 lakh rows |
| --- | --- |
| GET /api/feed, p95 | under 200 ms |
| POST /api/events, p95 | under 150 ms |
| Event accepted to visible on screen, p95 | under 5 s |

## 3. Architecture

```mermaid
flowchart LR
  S[Source services] --> N[Nginx]
  U[React UI] --> N
  N --> A[Spring Boot API x2]
  A -->|event + outbox, one transaction| DB[(MySQL)]
  R[Outbox relay] -->|reads| DB
  R --> Q[[RabbitMQ]]
  Q --> W[Render worker]
  Q -.after retries.-> D[[Dead-letter queue]]
  W -->|feed item + delivery row| DB
  L[Slack sender] -->|claims pending rows| DB
  L --> K[Slack webhook]
```

The relay, worker and Slack sender run inside the same application as the API. A config flag can split them into separate worker containers later without code changes. Nginx load balances the API (`/api/**`, `/actuator/**`), disables SSE proxy buffering, limits request rate and body size, and ends TLS in deployment. In local dev, the React app is served separately by Vite (`http://localhost:5173`, proxying `/api` to the backend).

### One request, traced

```mermaid
sequenceDiagram
  participant S as Billing service
  participant A as API
  participant DB as MySQL
  participant Q as RabbitMQ
  participant W as Worker
  participant K as Slack
  S->>A: POST /api/events
  A->>DB: insert activity_event (RECEIVED) + outbox
  A-->>S: 202 Accepted
  DB-->>Q: relay publishes, waits for confirm
  Q->>W: event id
  W->>DB: render, insert feed_item, delivery (PENDING), mark PROCESSED
  W-->>Q: ack after commit
  W->>K: Slack sender posts (separate loop)
  W->>DB: delivery SENT, or retry later, or FAILED
```

### Technology choices

| Choice | Why | What it costs |
| --- | --- | --- |
| Java 25, Spring Boot 4.2 (use your team’s 3.x if that is the standard) | Current line, supported by springdoc 3.3 | Newer APIs than most tutorials and AI answers |
| MySQL 8.4 LTS, Flyway | Required by you; versioned schema | Partitioning limits keys and foreign keys |
| RabbitMQ + outbox | Per-message retry and dead-lettering; publisher-subscriber | An extra container and a relay to write |
| React, TypeScript, Vite, React Router, Lucide | Routing, cursor paging, accessible flat UI with no extra data-fetching library | Manual request cancellation and dedup |
| Polling every 3 s *(superseded — planned change)* | Replaced by SSE + fanout (planned); polling `GET /api/feed/updates` remains as reconnect/fallback | Extra empty requests when idle |
| SSE with RabbitMQ fanout *(planned)* | One-way live push across multiple instances without Redis | Fetch-based SSE client (JWT), 25 s heartbeat, proxy buffering off |
| Quorum queues *(planned)* | Safer replicated queues, delivery limit, at-least-once dead-lettering | Existing classic queues must be deleted and redeclared |

**Not used, and why.** *Kafka*: its strengths are very high throughput and replaying a log for many consumer groups, neither needed at 100 per second; per-message retry and dead-lettering take more work. *Job table instead of RabbitMQ*: the closest alternative and simpler; a good trade-off to discuss at the review. *Redis*: the feed query is indexed, templates are a single-key lookup, and RabbitMQ already handles the live fanout. *Microservices, sharding, Elasticsearch*: no load or feature that needs them. *WebSockets*: updates are one-way; filters and test events are ordinary REST calls.

## 4. Data model

```mermaid
erDiagram
  activity_event ||--o{ outbox : queued_by
  activity_event ||--o| feed_item : renders_to
  activity_event ||--o| notification_delivery : announced_by
  feed_template ||..o{ feed_item : formats
  activity_event {
    bigint id PK
    string source
    string external_id
    string type
    datetime occurred_at
    json data
    string status
  }
  feed_item {
    bigint id
    datetime occurred_at
    bigint event_id
    string rendered_text
    boolean notable
  }
  feed_template {
    bigint id PK
    string event_type UK
    string template
  }
  notification_delivery {
    bigint id PK
    bigint event_id UK
    string status
    int attempts
  }
```

| Table | Columns | Keys and indexes, with reason |
| --- | --- | --- |
| activity\_event | id, source, external\_id, type, actor, actor\_id, subject, occurred\_at, data JSON, received\_at, status (RECEIVED, PROCESSED, FAILED), attempts, failure\_reason | PK id; UNIQUE (source, external\_id) for dedup; (status, received\_at) to find stuck or failed |
| outbox | id, event\_id, created\_at, published\_at | (published\_at, id) to find unpublished |
| feed\_item | id, occurred\_at, event\_id, source, type, actor, actor\_id, subject, rendered\_text, icon, notable, created\_at | PK (occurred\_at, id); KEY (id) for live updates; UNIQUE (event\_id, occurred\_at); (type, occurred\_at, id), (source, occurred\_at, id), (actor, occurred\_at, id), (actor\_id, occurred\_at, id) for filters |
| feed\_template | id, event\_type, template, icon, notable, version, updated\_at | UNIQUE event\_type; version for optimistic locking |
| notification\_delivery | id, event\_id, message, status (PENDING, SENT, FAILED), attempts, next\_attempt\_at, last\_error, sent\_at | UNIQUE event\_id, one post per event; (status, next\_attempt\_at) to claim due rows |
| feed\_facet | kind, value, label | PK (kind, value); fills filter dropdowns (with optional display label, e.g. actor name) without SELECT DISTINCT over 10 lakh rows |
| failed\_event *(built — Phase 8, V8)* | id, event\_id (nullable FK → activity\_event.id), source (nullable), external\_id (nullable), payload TEXT, reason VARCHAR(1000), status (FAILED, REPLAYED), failed\_at DATETIME(3), replayed\_at DATETIME(3) NULL | PK id; UNIQUE (event\_id); CHECK (status IN ('FAILED', 'REPLAYED')); INDEX (status, failed\_at); stores DLQ entries for listing and replay, including broken/malformed messages with `event_id = NULL` and raw `payload` text |
| app\_user *(built — auth-login, V9)* | id, email (`utf8mb4_0900_bin`, unique), display\_name, password\_hash (BCrypt), role (`ADMIN` \| `USER`), created\_at | PK id; UNIQUE `uq_app_user_email`; CHECK role; dashboard user accounts |
| producer\_user *(built — sample-apps, V2)* | id, email (`utf8mb4_0900_bin`, unique), display\_name, password\_hash (BCrypt), created\_at | PK id; UNIQUE `uq_producer_user_email`; per-app user accounts in each sample schema |

**How `failed_event` relates to `activity_event.status = FAILED` *(built — Phase 8)*.** When a valid `activity_event` exhausts 4 processing attempts or hits the RabbitMQ delivery limit, `activity_event.status` is set to `FAILED` (with sanitized `failure_reason`, no payload) **and** a single `failed_event` row is upserted referencing `event_id` (plus `source`, `external_id`, `reason`). When a broken or unparseable message reaches the DLQ with no matching `activity_event` row, it is stored in `failed_event` with `event_id = NULL` and raw `payload` text (using `TEXT` so malformed input never fails JSON parsing). Replaying a row (`POST /api/failed-events/{id}/replay`, ADMIN only) locks `failed_event` and `activity_event`, resets `status = RECEIVED` / `attempts = 0`, inserts a new `outbox` row, and marks `failed_event.status = REPLAYED` in one transaction (`409` for broken messages or duplicate replay clicks); if a replayed event fails again, its existing row flips back to `FAILED` (`replayed_at = NULL`).

**Collation.** `source`, `external_id`, `actor_id`, `type`, `event_type` and `feed_facet.value` use `utf8mb4_0900_bin` (case-sensitive) consistently across tables.

**Filtering by person.** Use `actor_id` when present; otherwise fall back to `actor`.

**Changes to the spec’s starting model, and why:** the sender’s id becomes external\_id beside our own numeric key; status columns support retries; icon and subject are copied to feed\_item so a page needs one table; outbox, delivery and facet tables are new.

**Time.** Store UTC in DATETIME(3); convert +05:30 and other offsets on input; the UI shows local time.

**JSON decimals.** MySQL `JSON` stores floating-point numbers as IEEE-754 doubles, keeping only about 15 significant digits for decimal values in `data`.

### Partitioning

feed\_item is partitioned by month with RANGE COLUMNS(occurred\_at), plus a catch-all for the future. A monthly job splits the next month out of the catch-all. MySQL imposes two limits, and both shape this design:

- Every unique key must include the partition column. So deduplication lives in activity\_event, which is **not** partitioned.
- Partitioned InnoDB tables cannot have foreign keys. So feed\_item.event\_id is enforced by the application.

At 10 lakh rows the indexes give the speed, not the partitions. Partitions help date-range queries and removing old months. Queries with no date filter must look in every partition, so measure both ways with EXPLAIN ANALYZE and record the result.

## 5. API contracts

- All endpoints need a JWT except `POST /api/auth/register`, `POST /api/auth/login`, and `/actuator/health`. `/actuator/health/readiness` checks only `readinessState` and `db` (not RabbitMQ), while `/actuator/health` still reports RabbitMQ. Every error has one shape: `{ timestamp, status, code, message, fieldErrors[] }`, never a stack trace.

| Endpoint | Request | Success | Errors |
| --- | --- | --- | --- |
| POST /api/auth/register *(built — auth-login)* | email, displayName, password (8–72 UTF-8 bytes; no `role` field — always creates `USER`) | 201 {accessToken, expiresAt, user} | 400, 409, 429 |
| POST /api/auth/login *(built — auth-login)* | email, password | 200 {accessToken, expiresAt, user} (identical error for unknown email & wrong password) | 400, 401, 429 |
| GET /api/auth/me *(built — auth-login)* | none (Bearer JWT) | 200 {id, email, displayName, role} | 401, 404 |
| POST /api/events | id?, source, type, occurredAt, actor?, actorId?, subject?, data? (64 KB max) | 202 {eventId, status} | 400, 401, 403, 413, 429 |
| POST /api/events/test | same body | 202 {eventId, status} | 400, 401, 403, 429 |
| GET /api/events/{id} *(built — ADMIN & USER)* | none | 200 event detail + optional Slack summary (`data`, `failureReason`, Slack `lastError` for `ADMIN` only) | 401, 403, 404 |
| GET /api/feed | type, source, actor, actorId, from, to, cursor, limit (50, max 100) | 200 {items, nextCursor, watermark} | 400, 401 |
| GET /api/feed/updates | since, same filters | 200 {items, watermark, hasMore} | 400, 401 |
| GET /api/feed/stream *(built — Phase 6)* | none | 200, text/event-stream (25 s heartbeat, no proxy buffering) | 400, 401, 503 |
| GET /api/feed/facets | none | 200 {types, sources, actors} (actors include optional `label` from `feed_facet.label`) | 401 |
| GET /api/feed/analytics *(built — Option B, no rollup table)* | hours? (1–168, default 24) | 200 {hours, from, to, buckets[{hour, source, count}], total} | 400, 401 |
| GET /api/failed-events *(built — Phase 8, admin only)* | status?, page, size | 200 page (no `payload`) | 400, 401, 403 |
| POST /api/failed-events/{id}/replay *(built — Phase 8, admin only)* | none | 202 {id, eventId, status} | 401, 403, 404, 409 |
| GET /api/feed-templates | page, size | 200 page | 401 |
| POST /api/feed-templates | eventType, template, icon, notable | 201 template | 400, 401, 403, 409 duplicate type |
| GET /api/feed-templates/{id} | none | 200 template | 401, 404 |
| PUT /api/feed-templates/{id} | full template + version | 200 template | 400, 401, 403, 404, 409 stale version |
| DELETE /api/feed-templates/{id} | none | 204 | 401, 403, 404 |
| POST /api/feed-templates/preview *(unsaved draft, any signed-in user)* | {eventType?, template, icon?, notable, sample} | 200 {text, icon, notable} | 400, 401 |
| POST /api/feed-templates/{id}/preview | sample event | 200 {text, icon, notable} | 400, 401, 404 |
| GET /api/notifications *(admin only)* | status?, page, size | 200 page | 400, 401, 403 |

## 6. How the hard parts work

### Duplicates and resends

- Insert the event and the outbox row in one transaction. On a duplicate-key error, roll back, read the existing row and return 202. The first copy wins; a different payload under the same id is logged.
- The spec does not require an id. When it is missing, external\_id is a SHA-256 of source, type, actor, actorId, subject, occurredAt and the data with sorted keys.
- The worker skips events already PROCESSED. The unique key on feed\_item catches two workers racing.

### Queue, retries and failure

- The relay claims unpublished rows with FOR UPDATE SKIP LOCKED, so two instances do not take the same rows, and marks them published only after RabbitMQ confirms.
- Queues are durable, messages persistent. The worker allows 4 total attempts, using durable TTL retry queues for delays of 5s, 30s, and 2m (no in-memory retry and no instant requeue except when retry/DLQ publish is unconfirmed). After the 4th failure it marks the event FAILED with a sanitized reason (no payload) and dead-letters the message.
- **Quorum queues and safe dead-lettering *(built — Phase 4)*.** `eventripple.events.work`, `eventripple.events.retry.{1,2,3}`, `eventripple.events.dlq`, `eventripple.events.dlq.parking`, and `eventripple.events.dlq.retry` are durable **quorum** queues. `eventripple.events.work` sets `x-delivery-limit: 5` so poison messages are dead-lettered; `dlq` and `dlq.parking` set `x-delivery-limit: -1` so dead-lettered messages are never dropped; `work`, retry queues, and `dlq.retry` use `x-dead-letter-strategy: at-least-once` with `x-overflow: reject-publish`.
- **Sweeper *(built — Phase 4)*.** `UnprocessedEventSweeper` re-queues events still `RECEIVED` after 5 minutes, skipping while `work` has waiting messages, unpublished outbox rows exist, or recent outbox rows exist.

### Slack

- The delivery row is written in the same transaction as the feed item. A separate loop sends about one message per second, honours Retry-After on 429, and stops after 5 attempts.
- Delivery is **at least once**: a crash after Slack accepts but before SENT is saved gives a duplicate post. An incoming webhook has no idempotency key, so say this openly.
- FeedNotifier has a mock and a real implementation, chosen by configuration. Seeding creates no delivery rows.

### Live feed and scrolling

History uses a keyset cursor on (occurred\_at, id). New arrivals cannot shift or repeat rows.

**SSE live updates *(built — Phase 6)*.** After the feed transaction commits (`@TransactionalEventListener(AFTER_COMMIT)`), the worker publishes the new item hint to the durable **RabbitMQ fanout exchange** (`eventripple.feed.live`). Each API instance binds its own ephemeral exclusive auto-delete queue (`eventripple.feed.live.<uuid>`), so every instance pushes live over `GET /api/feed/stream`. Because browser `EventSource` cannot attach an `Authorization` header, the UI uses a **fetch-based SSE client** with the JWT in the `Authorization` header (`?token=` / `?access_token=` in the URL is rejected: `400` with a valid header, `401` without one). Each client has its own bounded queue and **one dedicated virtual thread** (heartbeats every **25 s** go through the same queue), so a blocked or slow client is evicted without stalling other clients, the listener, or the worker. Open streams per instance are capped (`eventripple.sse.max-connections`, returning `503` with `ApiError` when full), idle streams close when the JWT expires, and Nginx disables proxy buffering (`proxy_buffering off` / `X-Accel-Buffering: no`). Failed live pushes are logged and swallowed so they never fail or retry event processing.

**Reconnect and polling fallback.** The SSE `id` field is **not** the recovery watermark, because database IDs can commit out of order. On reconnect (or when SSE is unavailable), the client calls `GET /api/feed/updates?since=<lastWatermark>` using its last watermark from `/api/feed` or `/api/feed/updates` (the highest id among rows older than 5 seconds, with a 3 second feed transaction timeout). Clients deduplicate by `id` and ignore items they already have.

New live items arriving over SSE always queue behind a **“Show N new events”** button so rows never jump while reading. Clicking it reveals them in time order with a brief fading tint.

### Rendering

- Placeholders: actor, subject, source, type, occurredAt and data.\*. A plain parser replaces them; no expression language, so a template cannot run code.
- Formatters make the spec’s example lines possible: `{{actor|title}}` gives Asha, `{{data.amount|money:data.currency}}` gives ₹12,000 with the en-IN locale. If currency is missing, the number is formatted without a currency symbol (no default to INR).
- Missing or null values render “—”. Unknown types render “{actor} · {type} · {subject}”.
- The line is stored at processing time. Editing a template never rewrites existing feed lines; the new wording applies only to lines created after the change.

## 7. Database queries, N+1 and replicas

**The main feed query, written by hand.** The redundant `occurred_at <= :at` gives MySQL a clear index range:

```sql
SELECT id, occurred_at, rendered_text, type, source, actor, icon, notable
FROM feed_item
WHERE type = :type
  AND occurred_at >= :from AND occurred_at < :to
  AND occurred_at <= :at
  AND (occurred_at < :at OR id < :id)
ORDER BY occurred_at DESC, id DESC
LIMIT 51;
```

- Build the WHERE clause from the filters actually given, with NamedParameterJdbcTemplate. The common `(:type IS NULL OR type = :type)` trick spoils index use.
- Fetch limit + 1 rows to know whether there is more. No total count.
- Check combined filters with EXPLAIN ANALYZE. Add (source, type, occurred\_at, id) only if it shows a need.
- Other native queries: outbox and delivery claiming with SKIP LOCKED, the facet upsert (`INSERT INTO feed_facet ... ON DUPLICATE KEY UPDATE label = COALESCE(VALUES(label), label)`), and the analytics rollup.

**N+1.** The feed reads one table into a projection, so it cannot occur there. It can occur in the delivery log (`NotificationDelivery.event`, `@ManyToOne(fetch = FetchType.LAZY)`). Production keeps **`@EntityGraph(attributePaths = "event")`** on `NotificationDeliveryRepository`, with `spring.jpa.open-in-view=false`. Tests compare all three fixes on 10 rows (`NotificationNPlusOneComparisonTest`, `NotificationBatchFetchComparisonTest`, and `SlackNotificationIntegrationTest.notificationsEndpointHasNoNPlusOneQueries`):

| Approach | SQL statements (10 rows) | Status | When to use | Trade-offs |
|---|---:|---|---|---|
| `LAZY` (no fetch hint) | **11** (`1 + 10`) | Avoid (demo in test) | Never when reading the association in a loop | Fires one extra `SELECT` per row |
| **`@EntityGraph`** | **1** (`2` with `Page` `COUNT(*)`) | **Production** | Derived Spring Data queries (`findAllByOrderByIdDesc`, `findByStatusOrderByIdDesc`) where you want eager loading per method without writing JPQL | Uses a `LEFT JOIN`; clean and declarative, and plays well with `Pageable` on `@ManyToOne` |
| **`JOIN FETCH`** | **1** | Test only | Custom JPQL/HQL queries with explicit join semantics (`INNER` vs `LEFT`), multi-level fetches, or conditions on the joined entity | For `@OneToMany` collections combined with pagination (`setMaxResults`), Hibernate warns `HHH90003004` and paginates in memory; fine on `@ManyToOne` |
| **Batch fetching** (`hibernate.default_batch_fetch_size`) | **4** (`1 + ceil(10/4)` with size `4`) | Test only | Safety net for unpredictable lazy graphs, or paginating `@OneToMany` collections safely without cartesian-product rows or in-memory paging | Still `1 + ceil(N/batch)` round trips instead of `1`, and a global setting can change queries across the whole app |

**Read replica: designed for, not built.** Replication lag would make the live feed miss fresh rows. If history reads ever load the primary, send only history queries to a replica through readOnly transaction routing, and keep writes and live updates on the primary.

**Viewing the schema.** Flyway alone changes the schema. Run Prisma Studio (`prisma@7.10.0`) directly on the host pointing at `127.0.0.1:${DB_PORT}` (port `${DB_VIEWER_PORT:-5556}`) to browse the data, since Studio validates the browser `Origin` header against its own listening URL. Never run `prisma migrate` or `db push` here.

## 8. Backend structure

```text
com.eventripple.activityfeed
  common/         errors, max body size filter, event type validation, pagination
  config/         rabbit, clock, jackson, messaging/slack/security/openapi properties, scheduling
  event/          controller, service, repository, dto, mapper, entity
  failedevent/    controller, service, repository, dto, mapper, entity (DLQ list & replay)
  feed/           controller, service, repository, dto, stream/ (SSE fanout & virtual threads)
  maintenance/    partition creation & 7-day outbox cleanup jobs (GET_LOCK)
  messaging/      outbox relay, consumer, DLQ consumer, sweeper, render/attempt services
  notify/         controller, service (FeedNotifier, Slack/Mock, NotificationSender), dto, mapper, entity
  observability/  Micrometer metrics (queue depth, DLQ, outbox backlog, failures)
  template/       controller, service, repository, dto, mapper, entity, render/
```

| Principle or pattern | Where it shows |
| --- | --- |
| Single responsibility | Controller handles HTTP, service handles rules, repository handles SQL |
| Open/closed, Strategy | A new formatter or renderer is a new class |
| Liskov and interface segregation | Mock and Slack notifiers are interchangeable behind a one-method interface |
| Dependency inversion | Services depend on FeedNotifier and EventPublisher, not on Slack or RabbitMQ |
| Publisher-subscriber | Event accepted, then worker consumes |
| Observer | Feed item created, then notification and facet listeners react in the same transaction |
| DTO | Entities never leave the service layer; hand-written mappers (e.g. `EventMapper`) convert them |

## 9. Security

- Spring Security resource server checks HS256 JWT signature and expiry (`JWT_SECRET` ≥ 32 bytes from env, default TTL **1 hour** / `3600s`).
- Dashboard auth endpoints (`POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me`) store BCrypt hashes in `app_user` (`V9__create_app_user.sql`), enforce **8 to 72 UTF-8 byte** passwords, always assign `USER` on registration, return the same `"Invalid email or password."` error for unknown email and wrong password (with a dummy BCrypt check), and rate-limit repeated failed logins and registrations with `429` + `Retry-After`.
- **Logout does not revoke an issued JWT.** Signing out clears browser `sessionStorage` only; an already-issued token stays valid until `exp`.
- The first `ADMIN` user is created optionally from `ADMIN_BOOTSTRAP_EMAIL`, `ADMIN_BOOTSTRAP_NAME`, and `ADMIN_BOOTSTRAP_PASSWORD` at startup, with **no default password**.
- A service token’s subject must equal the event’s source, so billing cannot post as another service. The test endpoint is exempt for UI users.
- Role claims enforce `ADMIN`-only access on template mutations, emit test event, failed events, replay, and Slack deliveries.
- Sample producer apps (`billing`, `crm`, `support`) use Spring Security server sessions with `HttpOnly`, `SameSite=Strict` app-specific cookies (`ER_BILLING_SESSION`, `ER_CRM_SESSION`, `ER_SUPPORT_SESSION`), `CookieCsrfTokenRepository` (`XSRF-BILLING`/`CRM`/`SUPPORT`, header `X-XSRF-TOKEN`), `producer_user` (`V2__create_producer_user.sql`), BCrypt 8–72 byte passwords, rate limiting (`429`), and signed-in `displayName` as default `actor`. Background outbox senders continue using their service JWTs.
- Escape &, < and > for Slack, so event data cannot ping a whole channel. React escapes text in the browser; sample apps insert server values strictly via `textContent`.
- Request size limit, rate limit at Nginx, parameterised SQL, secrets only in environment variables or a secrets manager.
- Reject occurredAt more than 5 minutes in the future, so a wrong clock cannot pin an item to the top.
- **Swagger UI** shows every API and DTO, enabled only under the `dev` profile.

## 10. UI design

EventRipple uses a flat navy left rail, an off-white page, white work areas and teal used sparingly. The design rules are strict and apply to every screen, the Figma frames and the code.

| Token | Value | Use |
| --- | --- | --- |
| Navy (text) | #0D2C6E | Text, headings, left rail, primary buttons, focus ring |
| Background | #FAFAFA | Page; white #FFFFFF for work areas |
| Accent (teal) | #00B3A4 | Notable rule, active navigation marker; never small text |
| Teal tint | #E6F6F4 | Selected row or filter |
| Hairline | #E7EAF0 | 1 px borders and row dividers |
| Headings | Sora, sans-serif fallback | Page titles, date headings |
| Body and controls | DM Sans, sans-serif fallback | Feed lines, forms, tables; tabular figures for times |
| Corners | 2 px (`rounded-sm`) | Buttons, inputs, drawers |

The product uses its own name and mark. Check layouts against reference screenshots before the Figma frames are final. Errors are shown with an icon and a plain sentence, not an extra colour.

### Rules

- No Inter font, gradients, glows, shadows, glass effects or floating cards.
- No pill badges, pulsing dots, emoji or three-column feature cards. Icons are thin line icons (Lucide), used only where they carry meaning.
- Layout is asymmetric: a narrow left rail, a wide reading column and an offset margin for filters.
- A notable event has a 3 px accent rule and the word “Notable”, so colour is never the only signal.
- Status is plain text: “Updated 10:14:05”, “Can’t reach the server. Retrying.”
- Loading shows flat hairline rows with no shimmer. Empty states are one sentence and one action, with no illustration.

### Wireframes

```text
DASHBOARD (desktop)
EventRipple│ Live feed                        │ Filters
           │ Updated 10:14:05                 │ Type    [All]
Feed       │ ──────────────────────────────── │ Source  [All]
History    │ 3 new events. Show them          │ Person  [All]
Rules      │ ──────────────────────────────── │
Emit event │▌10:14  Payment of ₹12,000         │
           │▌       received from Acme. Notable│
           │ ──────────────────────────────── │
           │ 10:09  Asha created invoice      │
           │        INV-104                   │

RULE EDITOR
Rules              │ invoice.created
────────────────── │ Template  [{{actor|title}} created ...]
invoice.created    │ Icon      [File]     [x] Notable
payment.received   │ ────────────────────────────────────────
New rule           │ Sample data        │ How it reads
                   │ Delete rule                 [Save rule]

EMIT EVENT
  Source, type, person, subject, time, data (JSON)
  [Send event]
  Accepted 10:14:03 / In feed 10:14:04 / Sent to Slack 10:14:05

HISTORY
  Type / Source / Person / From / To            Clear filters
  Monday, 21 December
  ────────────────────────────────────────
  10:14  Asha created invoice INV-104

PHONE
  One column, text tabs at the bottom, "Filters" opens a flat sheet.
```

**Phone navigation:** single column with a slide-out menu drawer (top bar button, backdrop, and Escape close), and a toggleable Filters panel on History.

**Implemented components (`frontend/src/`):** `AppShell`, `AnalyticsStrip`, `Button`, `EventDetailDrawer`, `FeedRow`, `Icon`, `Input` (`Input`, `Textarea`, `Select`), `ShortcutsDialog`, `SourceBadge`, `StatePanel`, `LoginPage`, `RegisterPage`, `LiveFeedPage`, `HistoryPage`, `RuleEditorPage`, `EmitTestEventPage`, `FailedEventsPage`, `SlackDeliveriesPage`.

### Copy

Write short, direct sentences and name the action: “Save rule”, “Send event”, “No events match these filters. Clear filters.”, “Couldn’t save. Another admin changed this rule. Reload it.” No marketing words such as “unleash”, “elevate” or “seamless”.

### Accessibility

Keyboard use, a visible navy focus ring, labelled inputs and politely announced new items. All server calls go through one module, `api/client.ts`. The next step is Figma frames at 1440 and 390 px widths.

## 11. Testing and quality

| Level | Tools | Covers |
| --- | --- | --- |
| Unit | JUnit, Mockito | Renderer, validation, cursor, retry rules |
| Integration | Spring Boot Test, Testcontainers (MySQL, RabbitMQ), WireMock | Every API with success and failure paths |
| Architecture | ArchUnit | Layer rules, no entities in controllers |
| Quality gates | JaCoCo 95%+ lines & 90%+ branches, PIT 85%+ on services, SonarQube in Docker | Build fails below the gate |
| Frontend | Vitest, React Testing Library, `@vitest/coverage-v8` | Components, states, filters, SSE/reconnect, ≥ 90% lines/statements/branches/functions |
| E2E | Playwright (isolated `eventripple_e2e` DB) | Key flow (template + live SSE without reload); History filters & combination; 3 consecutive runs, no fixed sleeps |
| Load | k6 | p95 for feed and ingest at 10 lakh rows |

### Edge cases that must have a test

- The same event sent 20 times at once gives one feed item (implemented in `EventIngestIntegrationTest`).
- Missing id; missing actor; null or nested data; unknown type; very long text; emoji.
- Bad type format, bad date, future date, body over 64 KB (fixed and chunked), bad cursor, from after to.
- Two events with the same occurred\_at across a page boundary.
- A late event arriving while someone scrolls.
- Worker stopped mid-job; RabbitMQ down during outbox relay (row stays unpublished, processed later — currently tested via spy; stopped-broker test planned).
- Slack returns 500, 429 or times out; retries end in FAILED.
- Template edited or deleted while events are queued; two admins save at once.
- Missing, expired or wrongly signed token; a service posting as another source.

## 12. Seed data, deployment and scaling

**Seed.** A script in the repository loads 10 lakh events and feed items across 90 days, at least three sources, with uneven types and actors, using multi-row inserts in chunks. It writes no outbox or delivery rows.

**Three sample apps *(backends and shared static UI — Step 1 Billing in progress; CRM & Support next)*.** Maven multi-module project (`sample-apps/`): shared library `producer-core` (including a single plain HTML, CSS, and JS page in `src/main/resources/static/` served directly by each app, no React, Vite, or npm) plus thin apps `billing-app` (`8091`), `crm-app` (`8092`), and `support-app` (`8093`) bound to `127.0.0.1`, each with its own main class, app-specific environment variables (ignoring backend `SERVER_PORT`/`DB_NAME`/`DB_USER`/`DB_PASSWORD`), MySQL schema (`sample_billing`, `sample_crm`, `sample_support`), scoped database user, transactional outbox (`FOR UPDATE SKIP LOCKED` in `READ COMMITTED`, connect/read timeouts safely below lease, stable `event_id` per row), exact `BigDecimal` JSON handling, and service JWT. The static page reads `GET /api/app-info` to render the app name and its two action buttons, saves via `/api/records`, polls `/api/records` and `/api/outbox`, and inserts all server data using `textContent`. Only `400`, `403`, and `413` become `FAILED`; `401`, `429` (`Retry-After`), `5xx`, network errors, and unexpected statuses retry indefinitely at capped exponential backoff with no max attempts.

**Observability *(built — Phase 4)*.** Sender `event_id` / `external_id` is attached to MDC across API, relay, worker, DLQ consumer, and Slack sender logs. Micrometer exports queue depth (`AmqpAdmin`), DLQ count, outbox backlog, oldest pending outbox/notification ages, processing failures, dead-letter count, notification failures, and sweeper requeues on `/actuator/metrics/**` (ADMIN only).

**Local.** `docker-compose.yml` starts `mysql` and `rabbitmq` by default, and adds `app1`, `app2`, and `nginx` (`profiles: ["full"]`) with SSE buffering disabled and ingest rate limiting. See [deployment-plan.md](deployment-plan.md) for the AWS plan, rolling deployments, and rollback procedure.

**Pipeline (`ci/Jenkinsfile`).** Checkout, Commit Message Format, Unchanged Flyway Files, Gitleaks Secret Scan, Maven Enforcer, Tests & JaCoCo Gate (`>= 95%` line / `>= 90%` branch) + Sample Apps, Frontend Checks (`npm ci`, typecheck, unit tests, build in `node:22.20.0-bookworm-slim`; Playwright E2E is manual), PIT Mutation Tests (`>= 85%`), SonarQube Analysis & Quality Gate, Docker Build, Trivy Image Scan, Isolated Smoke Test.

**AWS plan.** CloudFront and S3 for the UI; an Application Load Balancer (in place of Nginx) to ECS Fargate; RDS MySQL Multi-AZ; Amazon MQ for RabbitMQ; Secrets Manager; ECR; CloudWatch. Deploy by rolling update. Roll back to the previous task definition; keep migrations backward compatible so the old version still runs. Keep dev, staging and prod settings in separate Spring profiles.

**Scaling, in the order you would do it:** more API instances; separate worker containers; more consumers; a bigger database; a read replica for history; archive old partitions; only then consider Kafka or sharding.

## 13. Design changes (26 Dec 2026)

| Change | Before | After | Why | What it improves | What it costs | Status |
| --- | --- | --- | --- | --- | --- | --- |
| Live updates | 3 s polling only | SSE over RabbitMQ fanout published after commit; fetch client with JWT, 25 s heartbeat, no proxy buffering; `GET /api/feed/updates` on reconnect & fallback; client dedupes by `id` | Push new lines immediately across multiple instances | Lower latency and fewer idle requests | Extra fanout exchange, SSE connection handling, proxy buffering config | Built (Phase 6) |
| Sample producers | Simple emitter script | Three sample apps (`billing`, `crm`, `support`) from one multi-module codebase (`sample-apps/`), each Spring Boot with a shared plain HTML/CSS/JS page served from `producer-core`, own MySQL schema & outbox | Demonstrate real cross-service outbox flow end to end without an extra frontend build | Stronger review demo matching production setup; no Node/Vite needed for sample apps | Extra Java build, Compose, and maintenance effort | Backends + shared static UI built (Steps 1–2 verified; Compose/Dockerfile pending) |
| Dead-letter visibility & replay | Optional `activity_event?status=FAILED` retry only | `failed_event` table (new MySQL migration) with `GET /api/failed-events` and admin-only `POST /api/failed-events/{id}/replay`; stores broken messages with `event_id = NULL` and raw `payload TEXT` | Queues are hard to search and replay; malformed messages have no `activity_event` row | Searchable failure history and one-click replay | New migration, table, and replay state handling | Built (Phase 8; UI placeholder) |
| Observability | Health/readiness endpoints only | Sender `event_id` in every log line (MDC) + queue, DLQ, outbox backlog, and failure metrics | Trace one event end to end and spot stuck pipelines | Faster debugging and operational readiness | Small logging filter and Micrometer wiring | Built (Phase 4) |
| RabbitMQ queue durability | Classic durable queues | Durable quorum queues, `x-delivery-limit: 5` on work queue, at-least-once dead-lettering (`reject-publish` overflow) on retry queues | Better replication safety and poison-message protection | Higher reliability under broker/worker faults | Existing classic queues must be deleted and redeclared | Built (Phase 4) |
| Doc/code alignment | Mentioned MapStruct, `INSERT IGNORE` for facets, 10 parallel requests, unbuilt packages | Hand-written mappers (`EventMapper`), `ON DUPLICATE KEY UPDATE`, 20 parallel requests, accurate package status | Keep design doc truthful to the codebase | No misleading claims at review | Minor doc upkeep | Done |

## 14. Build plan and open questions

**Current status (28 Dec 2026):** Backend (`V1`–`V8`, ingest, outbox/relay, quorum queues, sweeper, maintenance, templates, feed/updates/facets/SSE, Slack sender, JWT security, MDC/metrics, `failed_event` replay, ArchUnit, JaCoCo ≥ 95%/90%, PIT ≥ 85%), main React dashboard (`TokenGate`, `LiveFeed`, `History`, `RuleEditor`, `EmitTestEvent`, Vitest ≥ 90% coverage, Playwright E2E on `eventripple_e2e`), multi-module `sample-apps/` (backends + shared static HTML/CSS/JS UI verified live), local SonarQube/Jenkins (`ci/`), and GitHub Actions (6 workflows) are built. **Still pending:** UI screens for Failed events and Slack deliveries (currently placeholders), sample apps Compose/Dockerfile (Step 3), Jenkins build running the updated `ci/Jenkinsfile` on `main`, and optional cloud deployment.

**Remaining build order** *(required features first, then SSE, sample apps, replay)*:

| Order / Date | Goal | Done when |
| --- | --- | --- |
| 1 · Sun 27 Dec | Required backend: template CRUD + preview (`version` optimistic lock), feed API (`/api/feed`, `/updates`, `/facets`), Slack (`FeedNotifier`, `notification_delivery` loop), JWT security | Every required API works with integration tests |
| 2 · Mon 28 Dec | Required UI: 4 screens (dashboard, rule editor, emit event, history), states, phone layout | All 4 screens work end to end |
| 3 · Tue 29 Dec | Required quality & ops: observability (MDC `event_id`, metrics), quorum queues (delete & redeclare classic queues), 10 lakh seed script, `EXPLAIN ANALYZE`, k6, JaCoCo 95% line / 90% branch, PIT 85%, Playwright E2E, Compose (2 instances + Nginx), Jenkinsfile, README | All required gates green |
| 4 · Wed 30 Dec | **SSE** (RabbitMQ fanout after commit, fetch client with JWT, 25 s heartbeat, no proxy buffering, reconnect via `/api/feed/updates`) | Live push works across 2 instances with polling fallback |
| 5 · Thu 31 Dec | **Three sample apps** (`billing`, `crm`, `support` — one codebase run 3 times, each with own MySQL schema & outbox) | All 3 apps produce events into EventRipple |
| 6 · Fri 1 Jan | **`failed_event` table & replay** (new migration, DLQ ingestion, `GET /api/failed-events`, `POST /api/failed-events/{id}/replay`) | Broken & failed events list and replay cleanly |
| 7 · Sat 2 – Sun 3 Jan | Buffer, fresh-clone test, review rehearsal | Ready for Mon 4 Jan review |

Write tests with each feature, commit in small steps, and note AI mistakes in AI\_LOG.md as they happen.

### To confirm

- The design review was listed for 24 Dec. Did it happen, and was there feedback to fold in?
- Which JWT method did System Design Day 1 teach?
- Which Spring Boot and Java versions did Mini Project 1 use?

### The trade-off to present

**RabbitMQ with an outbox instead of a job table.** You gain per-message retry, dead-lettering and separate scaling of workers. You give up simplicity: one more container, a relay, and a second place where work can be stuck.
