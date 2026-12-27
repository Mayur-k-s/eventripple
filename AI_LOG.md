# AI log

Mistakes the AI made while building EventRipple, how each was caught, and what was changed.
Design decisions are recorded separately in `docs/design.md`.

## 1. Database encryption was turned off in every environment

- **Date and step:** 25 Dec, project setup
- **What I asked for:** A Spring Boot skeleton with `dev`, `staging` and `prod` profiles.
- **What the AI did wrong:** It put `useSSL=false` and `allowPublicKeyRetrieval=true` in the shared `application.yml`, so `staging` and `prod` used them too.
- **Why it mattered:** The database connection would be unencrypted, and someone between the app and the database could capture the password.
- **How I noticed:** I reviewed the agent's list of choices that I had not asked for.
- **What I changed:** Moved both settings to `application-dev.yml`.
- **What I learned:** Check which profiles a setting applies to. Shortcuts for local work must stay in `dev`.

## 2. A schema test expected the wrong exception

- **Date and step:** 25 Dec, database schema
- **What I asked for:** A test proving the database rejects an invalid `status`.
- **What the AI did wrong:** The test expected `DataIntegrityViolationException`. Spring reports this MySQL CHECK error (3819) as `UncategorizedSQLException`.
- **Why it mattered:** The test failed although the database rule worked. Java code that catches only the expected exception would also miss this error.
- **How I noticed:** `./mvnw clean verify` failed.
- **What I changed:** The test now expects the broader `DataAccessException` and checks that the message names the constraint.
- **What I learned:** Confirm how a database error reaches Spring with a real database, not by assumption.

## 3. A setting for exact decimals did nothing

- **Date and step:** 25 Dec, receiving events
- **What I asked for:** Keep decimal values in `data` exact, because it holds money amounts.
- **What the AI did wrong:** It added `spring.jackson.deserialization.use-big-decimal-for-floats` to `application.yml`. The property had no effect with Spring Boot 4 and Jackson 3.
- **Why it mattered:** Amounts would be read as `Double`, which can lose precision, while the configuration looked correct.
- **How I noticed:** An integration test checking the exact value failed.
- **What I changed:** Removed the property and enabled `USE_BIG_DECIMAL_FOR_FLOATS` in `JacksonConfig.java`.
- **What I learned:** A setting is not proven until a test shows its effect.
- **Remaining limit:** MySQL JSON keeps only about 15 significant digits for decimals.

## 4. Two weaknesses in the queue processing plan

- **Date and step:** 26 Dec, outbox relay and RabbitMQ worker
- **What I asked for:** A plan for the outbox relay, the worker and retries.
- **What the AI did wrong:**
  - It planned `INSERT IGNORE` for `feed_item`.
  - It planned to wait up to 5 seconds for each message's confirmation while the relay held its row locks.
- **Why it mattered:** `INSERT IGNORE` can hide bad or shortened data. With 100 messages in a batch, waiting one at a time could hold locks for several minutes.
- **How I noticed:** Reviewing the plan before any code was written.
- **What I changed:** A plain `INSERT`, with repeats prevented by locking the event and checking its status. The relay now publishes the whole batch and then waits, with one shared 5 second limit.
- **What I learned:** Review the plan for how it behaves when something is slow or wrong, not only when everything works.

## 5. The database viewer could not work inside Docker

- **Date and step:** 25 Dec, database viewer
- **What I asked for:** Prisma Studio starting with the other containers.
- **What the AI did wrong:** The first plan only published the container's port, although Studio listens on `127.0.0.1` inside the container. The suggested port forwarder then failed too: Studio's `/bff` requests returned `403` because the browser's origin did not match Studio's own address.
- **Why it mattered:** The page loaded, but it could not show any data.
- **How I noticed:** The first problem at plan review; the second when the agent tested the requests and stopped.
- **What I changed:** Removed the `db-viewer` service and run Prisma Studio directly on my machine. Its security check was not disabled.
- **What I learned:** A page returning `200` does not mean the tool works. Check that real data loads.

---

# Design changes (26 Dec)

These are my design decisions, not AI mistakes. I compared my design with an updated one and took only its better parts, because switching completely would have meant redoing working, tested code.

## Added (planned, not built yet)

| Change | Before | Why | What gets better | Cost |
|---|---|---|---|---|
| Live updates by SSE with RabbitMQ fanout | Browser asks every few seconds | Polling makes requests even when nothing is new | New lines appear almost at once, on every app instance | Reconnect handling and more testing |
| Three sample apps (billing, CRM, support), each with its own outbox | No sender apps | Show real services sending events | The demo shows resending and recovery end to end | The largest amount of extra work |
| Failed-event table with replay | Status `FAILED` and a dead-letter queue | A queue is hard to search | Failures can be seen with a reason and sent again | A new table, APIs and screen |
| Event id in logs, plus metrics | Health check only | Problems are hard to trace | One event can be followed, and a growing backlog spotted | Small |
| Quorum queues and delivery limit | Classic durable queues | Safer queues in production | Messages survive a broker failure in a cluster, and crash loops stop | Queues must be recreated; little benefit on one local broker |

## Kept

| Kept | Instead of | Why |
|---|---|---|
| MySQL | PostgreSQL | My chosen database, already built and tested |
| Monthly partitions on `feed_item` | Partitioning later | Part of my requirements |
| Save first, then queue through an outbox | Queue first | Events are still accepted when RabbitMQ is down |
| `actor_id` | Name only | Two people can share a name |
| Optional event `id` | Required `id` | Senders without one can still send |
| Feature packages | Layer packages | A change stays in one place |

## Earlier decisions

- Editing a template does not rewrite old feed lines, because the feed is history.
- Processing gets 4 attempts, with waits of 5 seconds, 30 seconds and 2 minutes, then `FAILED`.
- Relays lock rows with `FOR UPDATE SKIP LOCKED`, so two instances take different rows.
- The feed uses cursor paging on `(occurred_at, id)`, so pages do not shift as events arrive.
- The backend is finished before React.

## Build order

Required features first, then SSE, the sample apps and replay.

---

# Phase log

## Phase 1 — Templates, feed APIs, and JaCoCo

- **Built:** `jacoco-maven-plugin:0.8.16` reporting; template CRUD + preview with `@Version` optimistic locking (`409` on stale version) and `updated_at` from `Clock`; `GET /api/feed` (dynamic SQL, keyset cursor on `(occurred_at, id)`, separate `actorId`/`actor` filters where `actor` matches only `actor_id IS NULL`); `GET /api/feed/updates` with 5s-lag watermark; `GET /api/feed/facets`; unit, integration, and N+1 statement-count tests.
- **Mistakes and fixes:**
  1. `FeedCursorTest` failed because `FeedCursor.decode` accepted negative `epochMillis` (`-1:1`). Added `epochMillis < 0` rejection.
  2. Initial `GET /api/feed/updates` capped rows with `id <= :watermark`, holding back fresh items. Removed the upper cap so fresh items return immediately while only the returned `watermark` lags by 5s (advancing to the last returned `id` when `hasMore=true` so paging cannot loop), with tests for both.

## Phase 2 — Slack notifications

- **Built:** `FeedNotifier` interface with `MockFeedNotifier` and `SlackWebhookNotifier` (`RestClient`), `SlackTextEscaper`, `notification_delivery` written for notable events in the same transaction as `feed_item`, `NotificationSender` (`FOR UPDATE SKIP LOCKED` + lease, HTTP call outside any DB transaction, `~1/s`, `Retry-After` handling, 5 attempts then `FAILED`), `GET /api/notifications` (`@EntityGraph`), WireMock and N+1 tests.
- **Mistakes and fixes:**
  1. `org.wiremock:wiremock:3.13.3` failed to start (`Jetty 11 is not present`) on Spring Boot 4's Tomcat classpath. Switched to `org.wiremock:wiremock-standalone:3.13.3`.
  2. `SlackWebhookNotifier`'s `java.net.http.HttpClient` hit `ResourceAccessException` against WireMock's HTTP/1.1 server. Configured `.version(HttpClient.Version.HTTP_1_1)` and surfaced the root-cause exception class name (never URL or body).
  3. Escaping `& < >` was initially applied when storing `notification_delivery.message` instead of only when sending to Slack. Moved escaping into `SlackWebhookNotifier.send` and updated the integration test to prove storage is unescaped and WireMock receives escaped text.

## Phase 3 — Security (JWT, roles, CORS, Swagger Authorize)

- **Built:** Spring Security HS256 OAuth2 resource server (`spring-boot-starter-security`, `spring-boot-starter-security-oauth2-resource-server`, `JWT_SECRET` ≥ 32 bytes from env with no default), role-based authorization (admin-only template writes and `POST /api/events/test`, service-token `subject == source` check returning `403`), CORS allow-list, `ApiError` JSON for `401`/`403`, Swagger open in `dev` only with Bearer `Authorize` button, `scripts/mint-dev-token.mjs`, and `SecurityIntegrationTest` + `DevSwaggerSecurityIntegrationTest`.
- **Mistakes and fixes:** None so far (updating this note only if verification reveals one).

## Phase 4 — Reliability, maintenance, and observability

- **Built:** Quorum queues (`x-delivery-limit: 5` on `work`, `x-delivery-limit: -1` on `dlq` and `dlq.parking`, `at-least-once` dead-lettering + `reject-publish` on `work`, retry queues, and `dlq.retry`), deleted and prepared redeclaration of the 5 empty classic queues in `eventripple-rabbitmq-1`; `DlqConsumer` marking delivery-limit dead-lettered valid events `FAILED`, preserving all dead-lettered/broken messages in `dlq.parking`, and delaying failures via `dlq.retry` to avoid tight requeue loops; `UnprocessedEventSweeper` skipping when `work` has waiting messages, unpublished outbox rows, or recent outbox rows (< 5m); `PartitionMaintenanceJob` and batched 7-day `OutboxCleanupJob` using MySQL `GET_LOCK`; MDC `eventId` logging; Micrometer gauges/counters via `AmqpAdmin` + DB (no RabbitMQ management API), with `/actuator/metrics/**` restricted to `ADMIN`.
- **Mistakes and fixes:** `QueueInformation.getMessageCount()` returns `long` in Spring AMQP 4.2.1; changed `EventRippleMetrics.queueDepth` return type from `int` to `long`.

## Phase 5 — Data volume and performance

- **Built:** `scripts/seed-1m.mjs` (1,000,000 `PROCESSED` rows over 90 past days, `billing`/`crm`/`support` only, no future timestamps, `created_at` spread with `occurred_at`, no outbox/notification rows, guarded by `ALLOW_DEV_SEED=true` and local `DB_HOST`), `scripts/cleanup-seed.sql`, `scripts/cleanup-k6.sql` (aborts if unpublished outbox or `RECEIVED` events remain), `scripts/k6/feed-and-ingest.js`, and `docs/performance-report.md`. Verified both cleanup scripts on a small batch before seeding 1M rows (200.57 s, 898M on disk).
- **Findings and fixes:** `EXPLAIN ANALYZE` caught `FeedQueryRepository.currentWatermark()` doing a **2,142 ms full table scan** (`MAX(id) WHERE created_at <= :cutoff`), causing baseline `k6` `GET /api/feed` to miss `< 200 ms` at **`2.46 s` p95**. Rewrote it to `SELECT id FROM feed_item WHERE created_at <= :cutoff ORDER BY id DESC LIMIT 1` (existing `idx_feed_item_id`, no new index migration needed), dropping query time to **0.03 ms warm** and `k6` `GET /api/feed` p95 to **`34.94 ms`** (100% success across 18,076 requests; `POST /api/events` p95 `66.66 ms` with two app instances running). Updated `TemplateAndFeedIntegrationTest.statementCountDoesNotGrowWithPageSize` because `currentWatermark()` switched from `queryForObject` to `query` (still constant 2 statements). Also fixed a redundant `WHILE` loop in `cleanup-seed.sql`, an unused `feedMeta` map and `proc.once("error")` listener leak in `seed-1m.mjs`, and added non-202 status logging to `scripts/k6/feed-and-ingest.js` after 9/1,498 baseline ingest failures went unlogged.
- **Deadlock fix (after official single-instance `k6` run):** The official single-instance `k6` run logged 7 HTTP `500` errors from MySQL deadlock `1213` on `INSERT INTO outbox`. `SHOW ENGINE INNODB STATUS` proved `OutboxRelay` under `REPEATABLE-READ` held `X locks gap before rec` on `idx_outbox_published_id` (`heap no 2`) while waiting on `PRIMARY id=3540`, colliding with `POST /api/events` waiting for insert intention in the same gap. Switched `OutboxRelay`, `NotificationSender`, `UnprocessedEventSweeper`, and `OutboxCleanupJob` (per batch) to `READ COMMITTED`, added a 3-attempt deadlock retry (`1213`) outside `writeTx` in `EventIngestService` preserving `1062` duplicate handling, and added 3 integration tests in `EventIngestIntegrationTest` (initial test used `inv.callRealMethod()` on a Spring Data proxy, which threw `MockitoException`; replaced with `entityManager.persist` + `flush`). Re-running single-instance `k6` gave **0/10,248 failures (`0.00%`)**, **0 new InnoDB deadlocks**, and **0 retry warnings**.

## Phase 6 — SSE live updates

- **Built:** `GET /api/feed/stream` (`Authorization` header only; `?token=`/`?access_token=` returns `400` with valid header, `401` without), durable fanout exchange `eventripple.feed.live` with per-instance exclusive auto-delete queues, `FeedLivePublisher` (`@TransactionalEventListener(AFTER_COMMIT)`, swallows publish failures so event processing never fails/retries), `FeedLiveConsumer`, `FeedStreamRegistry` (one virtual thread and bounded queue per client, heartbeats every 25s in the same queue, single writer per connection, slow-client eviction by interrupting only that client, `eventripple.sse.max-connections` returning `503` `ApiError`, closes on JWT expiry), `DispatcherType.ASYNC` handling in `SecurityConfig`, `AsyncRequestNotUsableException` handler in `GlobalExceptionHandler`, and `docs/design.md` note that SSE `id` is not the recovery watermark.
- **Mistakes and fixes:**
  1. Initial `FeedStreamRegistry` used `@Scheduled` for heartbeats, which never ran when `eventripple.messaging.relay-enabled=false` gated `@EnableScheduling` in `SchedulingConfig`. Replaced with a dedicated single virtual-thread `ScheduledExecutorService` inside `FeedStreamRegistry`.
  2. Initial `FeedStreamIntegrationTest` used `withPortBindings(5672)`, which dropped RabbitMQ's other exposed port bindings and caused Testcontainers startup to fail; switched to `addFixedExposedPort`. Also passed real `DB_*`/`RABBITMQ_*` properties to the second instance after `"DB_HOST=ignored"` caused `UnknownHostException: ignored`, and closed `HttpClient` in `SseTestClient.close()` so the test JVM exits cleanly.
  3. Initial `FeedStreamRegistryTest` checked `builder.build().toString()` instead of `part.getData()` and pushed 4 frames immediately into a queue of capacity 2 on the fast client; updated both so only the genuinely blocked slow client fills and gets evicted.

## Phase 7 — Sample producer apps (`billing`, `crm`, `support`, backends only)

- **Built:** `sample-producer/` (Java 25, Spring Boot 4.2.1) run 3 times on `127.0.0.1` (`8091`, `8092`, `8093`) with separate MySQL schemas (`sample_billing`, `sample_crm`, `sample_support`) and scoped users created via `scripts/create-sample-schemas.sh` (without resetting the volume or editing `.env`), Flyway `V1__create_producer_tables.sql` (`ddl-auto: validate`), `POST /api/records` (record + outbox with stable `event_id` in one tx, exact `BigDecimal` via `JacksonConfig`), `ProducerOutboxSender` (`FOR UPDATE SKIP LOCKED` in `READ COMMITTED`, HTTP strictly outside DB tx, startup check keeping `batchSize * (connectTimeoutMs + readTimeoutMs) < leaseSeconds`, `FAILED` only on `400`/`403`/`413`, indefinite capped-backoff retry on `401`/`429`/`5xx`/network/unexpected statuses with clear warnings on repeated `401`), `.env.example` placeholders, `README.md` setup/renewal/demo commands, and `docs/design.md` update. Verified live against EventRipple in `mock` mode including resending the same `billing` outbox row twice (`attempts=2`, 1 `activity_event`, 1 `feed_item`).
- **Mistakes and fixes:**
  1. `ProducerOutboxIntegrationTest` initially tested a 21-digit decimal (`12345678901234567.8912`), which MySQL `JSON` rounded to `1.234567890123457e16` (~15 significant digits limit). Updated to `123456789.1234` (matching `EventIngestIntegrationTest`).
  2. Initial `README.md` start commands overwrote `SERVER_PORT` inline before expanding `${SERVER_PORT}` in `AGGREGATOR_URL`. Saved `AGG_PORT="$SERVER_PORT"` first.
  3. First live demo command escaped `\$BILLING_DB_PASSWORD` inside `BILL_PID`; cancelled and reran cleanly.

## Pre-Phase 8 SOLID & naming refactor

- **Built:** Shared `MysqlErrors` and `ErrorResponseWriter` (`backend`); `TemplateValueFormatter` (`TitleCaseFormatter`, `MoneyFormatter`) + `EventPathResolver` + injected Jackson 3 `ObjectMapper` in `TemplateRenderer`; extracted `SseClientConnection`, `EventSourceAuthorizer`, `FeedTemplateMapper.toSampleEvent`, and tidied `OutboxRelay` / `EventRenderService`; reorganized `notify/` into `controller`/`dto`/`entity`/`mapper`/`repository`/`service` with `NotificationMapper`; converted `sample-producer/` into multi-module `sample-apps/` (`producer-core`, `billing-app`, `crm-app`, `support-app`) with app-specific env vars, typed `ApiError`, `OutboxService`, mappers, and byte-identical `V1__create_producer_tables.sql`; moved `FeedFilter`/`FeedCursor` to `feed.dto`; added ArchUnit `1.5.1` tests in both `backend` and `producer-core`; updated `Jenkinsfile`, `.gitignore`, `README.md`, and `docs/design.md`.
- **Mistakes and fixes:**
  1. Baseline `TemplateRendererTest` initially assumed Indian lakh grouping (`1,50,000`) and `USD` prefix for Java 25 `Locale.of("en", "IN")`; running baseline tests before refactoring revealed Java 25 CLDR outputs `₹150,000` and `$12,345,678,901,234.56`, so assertions were updated to match existing behavior.
  2. `sample-apps/producer-core` `ProducerOutboxIntegrationTest` failed on first run because it still set `PRODUCER_SOURCE` instead of importing `classpath:producer-defaults.yml` and setting `producer.source`/`producer.service-token`; updated test properties and all 4 modules passed.
  3. `backend` `ArchitectureTest` flagged `FeedQueryRepository` depending on `FeedFilter`/`FeedCursor` in `feed.service` (moved both to `feed.dto`) and `EventAttemptService`/`EventRenderService` living in `messaging` rather than `..service..` (updated rule to allow `..service..` and `..messaging..`).
  4. When starting all three sample apps with `.env` sourced, Spring Boot's relaxed binding mapped `SERVER_PORT=8081` from `systemEnvironment` directly onto `server.port`, overriding `application.yml` (`${BILLING_SERVER_PORT:8091}`). The initial `*ApplicationConfigTest` missed it by putting `application.yml` ahead of `backendDotEnv`. Added `ProducerApplicationRunner` (inserting `server.port`/`server.address` immediately before `systemEnvironment`) and fixed the config tests to match real Spring Boot precedence.

## Phase 8 — Failed events and replay

- **Built:** Flyway `V8__create_failed_event.sql` (`UNIQUE (event_id)`, nullable `event_id` for broken messages, `TEXT payload`, `CHECK (status IN ('FAILED', 'REPLAYED'))`, `utf8mb4_0900_bin` collation), `failedevent/` feature package (`controller`, `dto`, `entity`, `mapper`, `repository`, `service`), `GET /api/failed-events` (paged, no `payload`), admin-only `POST /api/failed-events/{id}/replay` (pessimistic locks on `failed_event` and `activity_event`, resets event + adds outbox row in one tx, `409` on broken message or second click), write paths in `EventAttemptService` (retries exhausted + flips replayed event back to `FAILED`) and `DlqConsumer` (delivery limit + broken messages with `x-failed-event-recorded` header to avoid duplicates across `dlq.retry`), non-destructive `scripts/import-dlq-parking.mjs` (`--dry-run` default), `README.md` `JAVA_HOME` + port `8081` check, and `FailedEventIntegrationTest` + `DlqConsumerUnitTest`.
- **Mistakes and fixes:**
  1. Initial `ConfirmedRabbitPublisher.sendAsyncRaw` declared `MessageBuilder builder = ...`, which failed to compile because Spring AMQP's fluent setters return `MessageBuilderSupport<Message>`. Changed to `var builder`.
  2. First full `clean verify` failed in existing tests because `SchemaIntegrationTest` asserted only Flyway versions `1`–`7`, and `Phase4ReliabilityIntegrationTest` / `MessagingIntegrationTest` `cleanState()` deleted `activity_event` before its new FK child `failed_event`. Updated all three tests.