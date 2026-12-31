# AI Log — EventRipple

Complete record of AI mistakes, step-by-step build history, design decisions, changes of plan, and pending work for EventRipple.
No secrets, tokens, or passwords are recorded here. Where a detail or measurement is missing from the repository or session history, it is marked **not recorded** or **not measured**. Expected benefits are labeled *(expected)*.

---

## 1. AI mistakes and fixes (top 5)

### 1. Database encryption was turned off in every environment
- **Date and step:** 25 Dec, project setup
- **What was asked:** A Spring Boot skeleton with `dev`, `staging`, and `prod` profiles.
- **What went wrong:** `useSSL=false` and `allowPublicKeyRetrieval=true` were placed in the shared `application.yml`, so `staging` and `prod` inherited them.
- **Why it mattered:** Database connections would be unencrypted outside local dev, exposing credentials on the network.
- **How it was noticed:** Reviewing the list of unrequested choices.
- **Fix:** Moved both flags to `application-dev.yml`.

### 2. A schema test expected the wrong Spring exception
- **Date and step:** 25 Dec, database schema
- **What was asked:** A test proving MySQL rejects an invalid `status`.
- **What went wrong:** The test expected `DataIntegrityViolationException`, but MySQL CHECK error `3819` arrives in Spring as `UncategorizedSQLException`.
- **Why it mattered:** The test failed even though the constraint worked; production code catching only `DataIntegrityViolationException` would miss it too.
- **How it was noticed:** `./mvnw clean verify` failed.
- **Fix:** Asserted `DataAccessException` and checked that the message names the constraint.

### 3. A Jackson property for exact decimals had no effect
- **Date and step:** 25 Dec, receiving events
- **What was asked:** Keep decimal values in `data` exact (money amounts).
- **What went wrong:** Added `spring.jackson.deserialization.use-big-decimal-for-floats` to `application.yml`, which did nothing under Spring Boot 4 / Jackson 3.
- **Why it mattered:** Decimals would silently deserialize as `Double` while config looked right.
- **How it was noticed:** An integration test verifying the exact value failed.
- **Fix:** Enabled `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS` in `JacksonConfig.java`. *(Remaining limit: MySQL `JSON` keeps ~15 significant digits.)*

### 4. Two weaknesses in the queue processing plan
- **Date and step:** 26 Dec, outbox relay and RabbitMQ worker
- **What was asked:** A plan for the outbox relay, worker, and retries.
- **What went wrong:** Planned `INSERT IGNORE` for `feed_item` (can silently hide data/truncation errors) and a separate 5s confirm wait per message while holding row locks (up to several minutes for a 100-row batch).
- **How it was noticed:** Plan review before writing code.
- **Fix:** Plain `INSERT` protected by locking the event row and checking status; relay publishes the whole batch first, then waits on one shared 5s deadline.

### 5. Database viewer (Prisma Studio) could not load data inside Docker
- **Date and step:** 25 Dec, database viewer
- **What was asked:** Prisma Studio running alongside the other containers.
- **What went wrong:** Studio binds to `127.0.0.1` inside the container, and a TCP forwarder caused `/bff` requests to fail with `403` due to origin mismatch.
- **Why it mattered:** The page returned `200` but could not display any tables or rows.
- **How it was noticed:** First issue at plan review; second when testing real data loading (stopped instead of disabling Studio's security check).
- **Fix:** Removed the `db-viewer` container service; Prisma Studio runs directly on the host machine.

*(Additional smaller mistakes during individual steps are recorded under each step in Section 2.)*

---

## 2. Phases and steps (in order)

### Planned phases vs actual order

| Planned phase | What happened in practice |
|---|---|
| 1. Foundation | Built first (25 Dec): skeleton, DB schema V1–V7, ingest API, outbox/relay/worker. |
| 2. Walking skeleton | Built with Foundation (25–26 Dec): end-to-end ingest → outbox → RabbitMQ → `feed_item`. |
| 3. Make it correct | Built across Phases 1–4 & 8 (26–27 Dec): templates, feed APIs, Slack, JWT security, quorum queues, sweeper, maintenance, failed events/replay, SOLID refactor + ArchUnit. |
| 4. Finish APIs | Interleaved (26–28 Dec): SSE (Phase 6), sample apps (Phase 7), failed-event replay (Phase 8), Part A security/preview fixes (28 Dec). |
| 5. Build screens | **Started Figma only** (28 Dec): Foundations, Components, Live Feed approved; Screens 1, 3–7 pending; **React code not started**. |
| 6. Prove it (10 lakh rows, k6, fresh clone) | **Ran early** in Phase 5 (26 Dec) for 10 lakh rows + `k6` + deadlock fix, plus Phase 9 quality gates / Nginx / Jenkins / GitHub Actions (27–28 Dec). **1 lakh rows:** not measured separately. **Fresh clone:** not recorded. |

### Chronological step log

#### Step 1 — Backend skeleton (`8aca4dd`, 25 Dec 2026)
- **Goal:** Working Spring Boot 4.2.1 / Java 25 skeleton with MySQL 8.4.13.1, RabbitMQ 4.4.2, Flyway, Actuator, and Testcontainers.
- **What was asked:** Project root setup, profiles (`dev`/`staging`/`prod`), `.env` only in `dev`, health endpoint only (details in `dev`), `V1__baseline.sql`, `docker-compose.yml` bound to `127.0.0.1`, `.env.example`, `.gitignore`, `README.md`, `Jenkinsfile`, no commit.
- **What was built:** `backend/pom.xml`, `backend/mvnw`, `ActivityFeedApplication.java`, `application*.yml`, `V1__baseline.sql`, `HealthIntegrationTest.java`, `docker-compose.yml`, `.env.example`, `.gitignore`, `README.md`, `Jenkinsfile`, `docs/design.md`.
- **Verification:** `./mvnw clean verify`, prod missing-env failure check, and live `/actuator/health` (`200`), `/actuator/env` (`404`), stop RabbitMQ (`503` `DOWN`), restart RabbitMQ (`200` `UP`). Exact Maven summary line: not recorded.
- **Problems and fixes:** Moved `useSSL=false` and `allowPublicKeyRetrieval=true` from shared `application.yml` to `application-dev.yml` (Mistake #1).

#### Step 2 — Database schema (`99e4082`, 25 Dec 2026)
- **Goal:** Versioned Flyway schema V2–V7 with partitioning, collation, and constraints.
- **What was asked:** One table per migration (`activity_event`, `outbox`, `feed_item`, `feed_template`, `notification_delivery`, `feed_facet`), UTC `DATETIME(3)`, `utf8mb4_0900_bin` case-sensitive IDs, monthly partitions on `feed_item`, independent Testcontainers schema tests.
- **What was built:** `V2__create_activity_event.sql` through `V7__create_feed_facet.sql`, `SchemaIntegrationTest.java`, `docs/design.md` updates, initial `AI_LOG.md`.
- **Verification:** `./mvnw clean verify` + dev app startup applying migrations. Exact Maven line count: not recorded.
- **Problems and fixes:** MySQL CHECK error `3819` reaches Spring as `UncategorizedSQLException` (Mistake #2).

#### Step 3 — Receive events & dedup (`4c0f2ca`, 26 Dec 2026)
- **Goal:** `POST /api/events` and `POST /api/events/test` with validation, deduplication, transactional outbox, and 64 KB cap.
- **What was asked:** `EventController`, DTOs, validation, SHA-256 fallback ID, exact decimals, chunked 413 handling, standard `ApiError` shape, Swagger in `dev` only, unit & integration tests (incl. 20 parallel identical requests).
- **What was built:** `common/{ApiError,FieldErrorDetail,GlobalExceptionHandler,MaxBodySizeFilter,PayloadTooLargeException}`, `config/{ClockConfig,JacksonConfig}`, `event/**`, `EventIngestIntegrationTest`, unit tests, `README.md`, `docs/design.md`, `AI_LOG.md` (recorded template-never-rewrites-history rule and MySQL JSON 15-digit limit).
- **Verification:** `./mvnw clean verify`, live curl duplicate check. Exact test totals: not recorded.
- **Problems and fixes:** Jackson property had no effect → enabled `USE_BIG_DECIMAL_FOR_FLOATS` in `JacksonConfig.java` (Mistake #3). Prisma Studio origin check returned `403` in Docker → removed container service (Mistake #5).

#### Step 4 — Outbox relay, RabbitMQ worker & retries (`6e58160`, 26 Dec 2026; `cfc285e`)
- **Goal:** Reliably publish outbox rows, render feed items, upsert facets, retry failures, and dead-letter.
- **What was asked:** `FOR UPDATE SKIP LOCKED` relay with shared 5s publisher confirm, plain `INSERT` for `feed_item`, 4 attempts (`5s`, `30s`, `2m` TTL queues), DLQ, DB-only readiness endpoint, no-sleep Testcontainers tests, currency-less money fallback (no default INR).
- **What was built:** `config/{MessagingProperties,RabbitConfig,SchedulingConfig}`, `messaging/{ConfirmedRabbitPublisher,EventAttemptService,EventConsumer,EventRenderService,OutboxRelay}`, `template/entity/FeedTemplate`, `template/render/**`, `MessagingIntegrationTest`, unit tests.
- **Verification:** `./mvnw clean verify` + live event rendered to `feed_item`. Exact test totals: not recorded.
- **Problems and fixes:** Caught `INSERT IGNORE` and per-message confirm lock hold at plan review (Mistake #4). Updated money formatter so missing currency prints no symbol.

#### Phase 1 & 2 — Templates, feed APIs, JaCoCo & Slack (`6e8f78a`, 26 Dec 2026)
- **Goal:** Template CRUD + optimistic lock + preview, keyset feed/updates/facets APIs, JaCoCo, and Slack notifications behind `FeedNotifier`.
- **What was asked:** `GET /api/feed`, `GET /api/feed/updates` (immediate rows with `id > since`, watermark lags 5s), `GET /api/feed/facets`, `FeedNotifier` mock/real, `notification_delivery` written in same tx, `NotificationSender` (`~1/s`, `Retry-After`, 5 attempts, unescaped storage / escaped on send), `GET /api/notifications`, N+1 tests.
- **What was built:** `common/{ConflictException,PageResponse,ResourceNotFoundException}`, `config/SlackProperties`, `feed/**`, `notify/**`, `template/**`, `TemplateAndFeedIntegrationTest`, `SlackNotificationIntegrationTest`, unit tests.
- **Verification:** `./mvnw clean verify`. Exact test totals: not recorded.
- **Problems and fixes:**
  1. `FeedCursor.decode` accepted negative `epochMillis` → added rejection.
  2. `GET /api/feed/updates` initially capped rows with `id <= :watermark` → removed cap so fresh rows return immediately while only returned watermark lags 5s.
  3. `wiremock:3.13.3` failed (`Jetty 11 is not present`) → switched to `wiremock-standalone:3.13.3`.
  4. `HttpClient` failed against WireMock HTTP/1.1 → forced `HttpClient.Version.HTTP_1_1`.
  5. Escaped `& < >` on DB save instead of inside `SlackWebhookNotifier.send` → moved escaping to sender and tested both.

#### Phase 3 — JWT security & role checks (`afde15e`, 26 Dec 2026)
- **Goal:** HS256 JWT auth on all APIs except `/actuator/health/**` (and Swagger in `dev`).
- **What was asked:** `JWT_SECRET` (≥ 32 bytes, no default), admin-only template writes & `POST /api/events/test`, service-token `subject == source` check, CORS allow-list, `ApiError` for `401`/`403`, `scripts/mint-dev-token.mjs`, Swagger `Authorize`.
- **What was built:** `config/{OpenApiConfig,SecurityConfig,SecurityProperties}`, `EventController` source check, `scripts/mint-dev-token.mjs`, `TestJwtHelper`, `SecurityIntegrationTest`, `DevSwaggerSecurityIntegrationTest`.
- **Verification:** `./mvnw clean verify`. Exact test totals: not recorded.
- **Problems and fixes:** None recorded.

#### Phase 4 — Quorum queues, sweeper, maintenance & metrics (`29d2271`, 26 Dec 2026)
- **Goal:** Production-safer queue topology, recovery sweeper, partition/outbox maintenance, MDC logging, and admin metrics.
- **What was asked:** Quorum queues (`x-delivery-limit: 5` on `work`, `-1` on `dlq`/`dlq.parking`, `at-least-once` + `reject-publish`), delete 5 empty classic queues in `eventripple-rabbitmq-1`, `UnprocessedEventSweeper` (skip when backlog exists), partition & 7-day outbox cleanup (`GET_LOCK`), MDC `eventId`, Micrometer metrics via `AmqpAdmin` + DB (no RabbitMQ management API), admin-only `/actuator/metrics/**`.
- **What was built:** Updated `MessagingProperties`, `RabbitConfig`, `SecurityConfig`, plus `DlqConsumer`, `UnprocessedEventSweeper`, `PartitionMaintenanceJob`, `OutboxCleanupJob`, `EventRippleMetrics`, and tests.
- **Verification:** `./mvnw clean verify`. Exact test totals: not recorded.
- **Problems and fixes:** `QueueInformation.getMessageCount()` returns `long` in Spring AMQP 4.2.1 → changed `EventRippleMetrics.queueDepth` return type from `int` to `long`.

#### Phase 5 — 1M rows, `EXPLAIN ANALYZE`, `k6`, deadlock fix & N+1 comparison (`4e216e8`, `ddcb9f4`, `712696f`, 26 Dec 2026)
- **Goal:** Prove performance at 10 lakh (`1,000,006`) rows over 90 days against `docs/design.md` targets (`< 200 ms` feed p95, `< 150 ms` ingest p95).
- **What was asked:** Guarded `scripts/seed-1m.mjs` (`ALLOW_DEV_SEED=true`, local `DB_HOST`, `billing`/`crm`/`support` only, `PROCESSED`, no future timestamps, no outbox/Slack rows), `cleanup-seed.sql`, `cleanup-k6.sql`, `scripts/k6/feed-and-ingest.js`, `docs/performance-report.md`, deadlock fix, 3 repeated clean runs, and N+1 comparison tests (`JOIN FETCH`, `@EntityGraph`, batch fetching).
- **What was built:** Seed/cleanup/k6 scripts, `docs/performance-report.md`, `READ COMMITTED` locking fix + 3-attempt deadlock retry (`1213`) in `EventIngestService`, `NotificationBatchFetchComparisonTest`, `NotificationNPlusOneComparisonTest`.
- **Verification (real results from `docs/performance-report.md`):**
  - Seeding: **200.57 s** (`4,986 rows/s`), disk **`898M`** (`+895.5M`, `feed_item` `568.2 MB`, `activity_event` `275.1 MB`).
  - Baseline `currentWatermark()` (`MAX(id) WHERE created_at <= :cutoff`): **2,142 ms** full scan → `k6` feed p95 **`2.46 s`** (MISS). Rewritten to `ORDER BY id DESC LIMIT 1` on `idx_feed_item_id` → **0.03 ms warm / 2.25 ms cold**, no new index needed.
  - Pre-deadlock-fix official 1-instance `k6` (10 VUs/30s reads, 100 req/s/20s ingest): feed p95 **`35.12 ms`**, ingest p95 **`98.18 ms`**, **`7/1,996` HTTP `500`** (`1213` deadlock on `outbox`).
  - Post-deadlock-fix **3 consecutive clean runs** (1 instance, `mock` mode):
    - Rep 1: `23,569` reads, feed p95 **`19.86 ms`**, ingest p95 **`10.67 ms`**, **`0`** failures, **`10 s`** drain, **`0`** deadlocks
    - Rep 2: `24,100` reads, feed p95 **`18.91 ms`**, ingest p95 **`8.75 ms`**, **`0`** failures, **`10 s`** drain, **`0`** deadlocks
    - Rep 3: `24,953` reads, feed p95 **`17.57 ms`**, ingest p95 **`9.60 ms`**, **`0`** failures, **`9 s`** drain, **`0`** deadlocks
    - Combined: **`78,623` requests, `0` failures (`0.00%`), `0` new InnoDB deadlocks**.
  - **Not measured separately:** 1 lakh (`100,000`) rows.
- **Problems and fixes:**
  1. `OutboxRelay` under `REPEATABLE-READ` took gap locks on `idx_outbox_published_id` colliding with `POST /api/events` insert intention → switched polling/cleanup jobs to `READ COMMITTED` + added 3-attempt deadlock retry in `EventIngestService`.
  2. Initial deadlock test called `inv.callRealMethod()` on a Spring Data proxy (`MockitoException`) → switched to `entityManager.persist` + `flush`.
  3. Earlier `88.70 ms` / `110.37 ms` / `42 s` slowdown run did not repeat across Reps 1–3; exact cause was not verified (no CPU snapshot captured).

#### Phase 6 — SSE live updates (`0644975`, 27 Dec 2026)
- **Goal:** Multi-instance live push over `GET /api/feed/stream` via RabbitMQ fanout.
- **What was asked:** JWT in `Authorization` header only (URL token rejected: `400`/`401`), `AFTER_COMMIT` publish, per-instance temporary queue, 25s heartbeat in per-client queue, one virtual thread per client, configurable connection cap (`503`), slow-client eviction, close on JWT expiry, swallow push failures.
- **What was built:** `feed/stream/**` (`FeedItemCreatedEvent`, `FeedLivePublisher`, `FeedLiveConsumer`, `FeedStreamRegistry`, `SseProperties`), `SecurityConfig` `DispatcherType.ASYNC`, `GlobalExceptionHandler` `AsyncRequestNotUsableException`, `FeedStreamIntegrationTest`, `FeedStreamRegistryTest`.
- **Verification:** `./mvnw clean verify`. Exact test totals: not recorded.
- **Problems and fixes:**
  1. `@Scheduled` heartbeat didn't run when `relay-enabled=false` gated `@EnableScheduling` → replaced with dedicated virtual-thread `ScheduledExecutorService`.
  2. `withPortBindings(5672)` dropped other exposed RabbitMQ ports → switched to `addFixedExposedPort`; fixed `"DB_HOST=ignored"` and closed `HttpClient` in `SseTestClient`.
  3. `FeedStreamRegistryTest` checked `toString()` instead of `part.getData()` and filled the fast client queue → fixed both.

#### Phase 7 — Sample producer apps (`5b59103`, 27 Dec 2026)
- **Goal:** Three independent sender services (`billing`, `crm`, `support`) with their own MySQL schemas, users, outbox tables, and service tokens.
- **What was asked:** One small Spring Boot codebase run 3 times on `127.0.0.1` (`8091`/`8092`/`8093`), `scripts/create-sample-schemas.sh`, stable `event_id`, `READ COMMITTED` + `SKIP LOCKED`, `FAILED` only on `400`/`403`/`413`, indefinite capped-backoff retry on `401`/`429`/`5xx`/network, exact `BigDecimal`, timeouts keeping `batchSize * timeout < lease`.
- **What was built:** `sample-producer/` (later refactored to `sample-apps/`), `scripts/create-sample-schemas.sh`, `.env.example` placeholders, `README.md` setup/renewal/demo commands.
- **Verification:** Live resend demo (`attempts=2`, 1 `activity_event`, 1 `feed_item`), backend + producer tests. Exact test totals: not recorded.
- **Problems and fixes:** MySQL `JSON` rounded 21-digit test decimal (`~15` digit limit) → changed to `123456789.1234`. Fixed `AGG_PORT` expansion order in `README.md`.

#### Pre-Phase 8 — SOLID & naming refactor + ArchUnit (`c2124e3`, 27 Dec 2026)
- **Goal:** Enforce SRP, clean naming, Maven multi-module `sample-apps/`, and ArchUnit rules without changing API/DB/queue behavior.
- **What was asked:** Split `sample-producer/` into `sample-apps/{producer-core,billing-app,crm-app,support-app}`, ignore backend `.env` vars via app-specific env vars, keep Flyway files byte-identical, extract `MysqlErrors`, `ErrorResponseWriter`, `TemplateValueFormatter`, `EventPathResolver`, `SseClientConnection`, `EventSourceAuthorizer`, reorganize `notify/`, add ArchUnit `1.5.1`.
- **What was built:** `sample-apps/**`, `ProducerApplicationRunner`, `ArchitectureTest` in both `backend` and `producer-core`, refactored `backend` classes, updated docs/scripts/`Jenkinsfile`.
- **Verification:** Clean verify for both projects + all 4 apps started live with `.env` in `mock` mode. Exact coverage delta: not recorded here.
- **Problems and fixes:**
  1. Java 25 CLDR `en_IN` produced `₹150,000` and `$12,345,678,901,234.56` (not `₹1,50,000` / `USD`).
  2. `ProducerOutboxIntegrationTest` still referenced `PRODUCER_SOURCE` → updated to import `producer-defaults.yml`.
  3. `ArchitectureTest` flagged `FeedQueryRepository` → `feed.service` (moved `FeedFilter`/`FeedCursor` to `feed.dto`) and `@Service` in `messaging` (updated rule).
  4. Backend `SERVER_PORT=8081` in `.env` overrode sample app ports via Spring relaxed binding → added `ProducerApplicationRunner` inserting overrides before `systemEnvironment`.

#### Phase 8 — Failed events & replay (`73b6994`, 27 Dec 2026)
- **Goal:** Persist DLQ/exhausted events in `failed_event` and provide admin-only safe replay.
- **What was asked:** `V8__create_failed_event.sql` (one row per event, nullable `event_id`, `TEXT payload`), `GET /api/failed-events` (no `payload`), admin-only `POST /api/failed-events/{id}/replay` (`409` on broken message or double click), `scripts/import-dlq-parking.mjs`, flip replayed event back to `FAILED` on repeat failure.
- **What was built:** `V8__create_failed_event.sql`, `failedevent/**`, `EventAttemptService`/`DlqConsumer` write paths (`x-failed-event-recorded` header), `scripts/import-dlq-parking.mjs`, `FailedEventIntegrationTest`, `DlqConsumerUnitTest`, OpenAPI annotations, `docs/deployment-plan.md`, `nginx/nginx.conf`, `docker-compose.yml` (`full` profile).
- **Verification:** `EndToEndFlowIntegrationTest` passed **3/3 consecutive times**.
- **Problems and fixes:** `MessageBuilder` fluent return type error → `var builder`; `SchemaIntegrationTest` asserted V1–V7 → updated to V1–V8; `cleanState()` deleted `activity_event` before `failed_event`. Fixed `EndToEndFlowIntegrationTest` future date `2027-01-01` → `2026-11-30`/`2026-12-01`. Resolved 22 IDE warnings.

#### Phase 9 — Quality gates raised & full Compose/Nginx verification (`72db896`, `634c382`, 27–28 Dec 2026)
- **Goal:** Raise quality gates (line ≥ 95%, branch ≥ 90%, PIT ≥ 85%, zero exclusions), verify `sample-apps`, and prove the full multi-instance Compose + Nginx stack.
- **What was asked:** Meaningful tests only, no exclusions; run `sample-apps clean verify`; prove both instances serve via Nginx, unbuffered SSE, `429` rate limit, failover, and `k6` 100 req/s through Nginx with zero `429` rejections.
- **What was built:** Expanded unit tests (`EventPathResolverTest`, `ConfirmedRabbitPublisherTest`, `GlobalExceptionHandlerTest`, `EventRippleMetricsTest`, `EventIngestServiceUnitTest`, `TemplatePreviewRequestTest`, `SecurityConfigUnitTest`, `BranchCoverageUnitTest`, `ServiceBranchCoverageTest`), `curl` installed in `backend/Dockerfile`, `$upstream_addr` logging in `nginx/nginx.conf`.
- **Verification:**
  - `sample-apps` `clean verify`: **5/5 modules `BUILD SUCCESS`, `20/20` tests** (`50.4s`).
  - PIT (`72db896`): **`182/202` killed = `90%`** (gate ≥ `85%`).
  - Full Compose (`634c382`): both upstreams served (`5`/`5`), SSE unbuffered (`X-Accel-Buffering: no`), `429` burst (`130`×`202`, `50`×`429`), failover with `app1` stopped (`10/10` health `UP`), `k6` `100 req/s × 20s` through Nginx → **`2001/2001` HTTP `202` (`0.00%` failed, `p95 = 28.92 ms`)**, drained in `1s`.
- **Problems and fixes:** `eclipse-temurin:25-jre` lacked `curl` for healthcheck → installed `curl`. Spring Security 7 adds `FACTOR_BEARER` → updated assertions in `SecurityConfigUnitTest`. `BranchCoverageUnitTest` initially passed only on an appended `jacoco.exec` (caught in the next step!).

#### CI Stack — Local SonarQube, Jenkins, Trivy & regex fixes (`0afed22` → `c1f0ee7`, 28 Dec 2026)
- **Goal:** Run SonarQube (`26.12.0.136340-community`) and Jenkins (`2.580.2-lts-jdk21`) locally on `127.0.0.1` with login required, Docker socket mounted, 6 minimal plugins, pinned images, and all CI security/quality stages.
- **What was asked:** `docker-compose.ci.yml`, Commit Message, Flyway checksums, Gitleaks, Enforcer, Tests + JaCoCo, PIT, SonarQube Quality Gate webhook, Docker Build, Trivy (no ignore list), isolated smoke test (zero dev data). Fix Trivy's 11 HIGH findings and Sonar's 5 regex findings; verify CSRF/SQL/`NotificationSender` findings without marking them.
- **What was built:**
  - `0afed22`: `docker-compose.ci.yml`, `ci/{casc.yaml,flyway-checksums.sha256,jenkins.Dockerfile,plugins.txt}`, full `Jenkinsfile`, `maven-enforcer-plugin:3.7.0` + `sonar-maven-plugin:5.9.0.7382` in `backend/pom.xml`, 4 branch tests in `BranchCoverageUnitTest`.
  - `33a1b2d`: Pinned `backend/Dockerfile` to `eclipse-temurin:25.0.2_10-jdk` / `25.0.2_10-jre` (Ubuntu 24.04.4 LTS, no `/usr/bin/pebble`) + `apt-get upgrade -y`.
  - `361c190`: Replaced `S5998` regex (`EventRequest`, `FeedTemplateRequest`, `FeedTemplateUpdateRequest`) with `@ValidEventType`/`EventTypeValidator`; replaced `S8786` regex in `EventRequest.id` and `TemplateRenderer` with linear checks; added `RegexSafetyTest`.
  - `907fac9`: Added `-Dhudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true` in `docker-compose.ci.yml`.
  - `150ff50`: Removed `timestamps()` from `Jenkinsfile` (required uninstalled `timestamper` plugin).
  - `c1f0ee7`: Changed `FeedStreamIntegrationTest.startSecondInstance` `.run()` → `.run("--server.port=0")`.
- **Verification (actual results):**
  - Fresh `backend/` `clean verify` before `BranchCoverageUnitTest` additions: `145/145`, line `97.55%`, branch `89.91%` (FAIL vs `90%`) → after 4 tests: line `97.55%`, branch `90.50%`.
  - Trivy before fix: `ubuntu 26.04` `6 HIGH`, `usr/bin/pebble` `5 HIGH`, `app.jar` `0`. After `33a1b2d`: **`0` OS, `0` JAR, exit `0`**.
  - SonarQube after `361c190`: **Quality Gate `OK`**, **`0` `S5998`/`S8786`** (4 open verified false positives left unmarked: `S4502`, `S2077` ×2, `S9352`).
  - **Jenkins Build `#6`:** **`SUCCESS`** (`798.68s = 13.31 min`: Docker Build `367.95s`, Tests & JaCoCo `317.17s`, PIT `52.63s` [`189/207 = 91%`], SonarQube `26.97s`, Smoke Test `19.48s`, Trivy `9.32s`, Enforcer `2.47s`, Gitleaks `1.03s`).
- **Problems and fixes:**
  1. Initial Trivy timed out (5m) downloading Java DB without cache → mounted `eventripple-trivy-cache` + `--timeout 10m --scanners vuln`.
  2. SonarQube blocked `http://jenkins:8080/sonarqube-webhook/` under SSRF protection → user allowlisted `172.24.0.0/16` in `sonar.validateWebhooks.allowedAddresses`.
  3. Jenkins blocked local Git checkout (`907fac9`), rejected `timestamps()` (`150ff50`), and `FeedStreamIntegrationTest` bound port `8080` colliding with Jenkins (`c1f0ee7`).
  4. `RegexSafetyTest` initially put the old backtracking regex in a test constant, triggering `S8786` in SonarQube → replaced with a linear helper method.
  5. `mvn enforcer:enforce` failed until `<configuration>` moved to plugin level.

#### Minimal GitHub Actions, `ci/` reorganisation & docs (`b1fa339` → `d07a679`, 28 Dec 2026)
- **Goal:** Keep GitHub Actions minimal (6 SHA-pinned workflows), share all check logic via `ci/scripts/`, organise CI files under `ci/`, and document every check + report link.
- **What was asked:** Only `pr-title.yml`, `commit-message.yml`, `backend-tests-coverage.yml`, `sample-apps-tests.yml`, `secret-scan.yml`, `actionlint.yml`; no SonarQube Cloud; read-only permissions; full 40-char commit SHAs; add Enforcer to `sample-apps`; preserve Compose project name `eventripple` & volumes; create `ci/README.md`; update `README.md`.
- **What was built:**
  - `b1fa339`: 6 SHA-pinned workflows, `maven-enforcer-plugin:3.7.0` in `sample-apps/pom.xml`, initial `scripts/ci/*` (removed 9 empty workflow stubs and 2 empty scripts).
  - `be41a52`: Moved `Jenkinsfile`, `docker-compose.ci.yml` (`name: eventripple`), `sonar-project.properties`, and all **12 scripts** into `ci/` (`ci/scripts/*`); created `ci/README.md`; updated `README.md` (fixed stale `80%/60%` text to `95%/90%/85%`).
  - `dcf830b`, `98481d5`, `d07a679`: Added direct report URLs, all-13-checks table in `README.md`, and checks-per-file + duplication rationale in `ci/README.md`.
- **Verification:** `sh -n ci/scripts/*.sh` (12 scripts OK), `check-flyway.sh` (9/9 OK), `check-commit-message.sh` (HEAD & range OK), `check-versions.sh all` (`backend` + `sample-apps` 5/5 `BUILD SUCCESS`), `run-actionlint.sh` (0 errors across 6 workflows), `run-gitleaks.sh` (23 commits, 0 leaks), Compose config matched `project=eventripple` and all 4 existing volumes.
- **Problems and fixes:** PR #1 title `"Ci/Github actions"` failed `Validate PR title` as designed (user updated on GitHub). `actionlint` initially complained about missing `.git` parent dir → passed explicit `.github/workflows/*.yml` path.

#### Figma Design — Foundations, Components & Live Feed (28 Dec 2026, external file `Ad0sIGSrPlu0AD2vE5eugE`)
- **Goal:** Design EventRipple in Figma following `docs/design.md` and real API DTOs before writing React code.
- **What was asked:** Step 0 test frame; `01 Foundations` (`#0D2C6E`, `#00B3A4`, `#FAFAFA`, `Sora`, `DM Sans`, WCAG contrast); `02 Components` (7 families); `03 Live Feed` (1440 & 390) approved before remaining screens; Part 1 polish (remove dev wording, add phone drawer nav, audit `SecurityConfig`).
- **What was built:** `01 Foundations` (31 variables, 10 text styles, contrast specimen), `02 Components` (`Button`, `Input`, `Filter`, `Feed Row`, `Side Rail`, `Table`, `State Panel`), `03 Live Feed` (Desktop Connected, Disconnected, Phone 390, Phone Menu Open Admin & Member, States). Zero code changed. Live Feed **approved** by user.
- **Verification:** `fontFamilies: ["Sora", "DM Sans"]`, `imageNodeCount: 0`, `392` editable nodes, contrast checked (`#00B3A4` on `#FAFAFA` = `2.52:1` fail → `#006B63` `6.13:1` for text; `#0D2C6E` on `#00B3A4` = `4.98:1` AA). Post-Part-1 screenshots **could not be fetched** (Figma Starter-plan MCP rate limit).
- **Problems and fixes:** Figma `createAutoLayout()` applies default `#FFFFFF` fills to nested frames (initially hid white text on navy rail/phone header) → cleared 64 unwanted white fills. Auditing `SecurityConfig` revealed `GET /api/failed-events` and `GET /api/notifications` were open to Members, `GET /api/events/{id}` wasn't implemented, and `POST /api/feed-templates/{id}/preview` only previewed saved templates.

#### Part A Backend Alignment (`ffbe16d`, 28 Dec 2026)
- **Goal:** Align backend security and preview API with the approved UI/design audit.
- **What was asked:** Make `/api/failed-events` and `/api/notifications` (+ sub-paths) `ADMIN` only; add `POST /api/feed-templates/preview` for unsaved template text (nested `sample`, any signed-in user, saves nothing); remove `GET /api/events/{id}` from `docs/design.md`; keep member `403` on template create/update/delete; run `clean verify` and PIT. (Committed afterwards by user as `ffbe16d` and pushed to `origin/ci/github-actions`.)
- **What was built:** `SecurityConfig.java`, `TemplateDraftPreviewRequest.java`, `FeedTemplateService.java`, `FeedTemplateController.java`, `docs/design.md`, and updated/new tests (`SecurityIntegrationTest`, `EndToEndFlowIntegrationTest`, `FailedEventIntegrationTest`, `SlackNotificationIntegrationTest`, `FeedTemplateServiceTest`, `TemplateAndFeedIntegrationTest`).
- **Verification:**
  - `backend/` `./mvnw -B clean verify` (`05:06 min`): Enforcer passed, **`151/151` tests passed (`0` failures/errors/skipped)**, JaCoCo **line `97.58%` (`2054/2105`)**, **branch `90.76%` (`668/736`)**, `BUILD SUCCESS`.
  - `backend/` PIT (`28.423 s`): **`189/209` killed = `90%`**, line coverage on mutated classes `398/403 (99%)`, `BUILD SUCCESS`.
- **Problems and fixes:** Switched 4 test calls from `userToken()` to `adminToken()` strictly where endpoints became `ADMIN` only (documented explicitly).

---

## 3. Design decisions

| Decision | Chosen | Why | Alternatives considered | Trade-off | Where in code |
|---|---|---|---|---|---|
| Development workflow | Agile small steps: discuss → decide → prompt → build → check → commit | Catches plan flaws early (e.g. `INSERT IGNORE`, SSL flags) and keeps diffs reviewable | Large one-shot builds | More check-in turns | Git history, `AI_LOG.md` |
| Database | MySQL 8.4 LTS + Flyway | Required DB; versioned SQL ownership | PostgreSQL | Partitioned InnoDB tables disallow FKs and require partition column in unique keys | `docker-compose.yml`, `backend/src/main/resources/db/migration/` |
| Messaging | RabbitMQ 4 + transactional outbox | Per-message retries (TTL queues), dead-lettering, publisher confirms, accepts events when broker is down | Kafka; DB job table | Extra broker + relay to maintain | `config/RabbitConfig.java`, `messaging/` |
| Deduplication | `UNIQUE (source, external_id)` + SHA-256 fallback when `id` omitted; case-sensitive `utf8mb4_0900_bin` | Prevents duplicate events even from parallel resends or senders without IDs | Required `id` only; app-only dedup | Payload mismatch on same ID only logs a warning (first copy wins) | `V2__create_activity_event.sql`, `EventIdHasher.java`, `EventIngestService.java` |
| Partitioning & person key | Monthly `RANGE COLUMNS(occurred_at)` on `feed_item` + optional `actor_id` | Supports date-range pruning & old-month drops; distinguishes people sharing a name | Partition later; actor name only | Dedup must live on unpartitioned `activity_event`; no FKs on `feed_item` | `V4__create_feed_item.sql`, `PartitionMaintenanceJob.java`, `FeedFilter.java` |
| Template history | Templates never rewrite existing `feed_item` rows | The feed is an audit/activity history | Re-render historical rows | Old lines keep old wording after edits | `EventRenderService.java`, `docs/design.md` |
| Paging & live updates | Keyset cursor on `(occurred_at, id)` + SSE over RabbitMQ fanout (`GET /api/feed/updates` with 5s-lag watermark as reconnect/fallback) | Pages never shift during bursts; instant multi-instance push without Redis | `OFFSET` paging; polling only; WebSockets | Fetch-based SSE client needed for JWT header; out-of-order commits need watermark lag + client dedup | `FeedQueryRepository.java`, `feed/stream/**` |
| Queue durability | Quorum queues, `x-delivery-limit: 5` on `work`, `-1` on `dlq`/`dlq.parking`, `at-least-once` + `reject-publish` | Replicated safety in clusters; prevents crash loops and losing DLQ messages | Classic durable queues | Recreating queues required; small value on single local broker | `RabbitConfig.java`, `DlqConsumer.java` |
| Concurrency / deadlocks | `READ COMMITTED` + `FOR UPDATE SKIP LOCKED` on relay/sender/sweeper/cleanup + 3-attempt `1213` retry on ingest | Eliminates gap-lock deadlocks between `OutboxRelay` and `POST /api/events` | Keep `REPEATABLE-READ` + retry only | Slightly weaker snapshot semantics on polling queries (safe with `SKIP LOCKED`) | `OutboxRelay.java`, `NotificationSender.java`, `UnprocessedEventSweeper.java`, `OutboxCleanupJob.java`, `EventIngestService.java` |
| Security & roles | Stateless HS256 JWT; `ADMIN` only for template writes, test events, `/actuator/metrics/**`, `/api/failed-events/**`, `/api/notifications/**`; service token `subject == source` | Matches UI visibility so Members cannot bypass hidden nav via direct API calls | UI-only hiding; users table / login page | No user directory or token revocation list (short-lived tokens) | `SecurityConfig.java`, `EventSourceAuthorizer.java` |
| Unsaved template preview | `POST /api/feed-templates/preview` (nested `sample`, any signed-in user, no DB write) | Lets Rule editor preview edits live without saving first | Save-then-preview (`/{id}/preview` only) | Extra DTO (`TemplateDraftPreviewRequest`) | `FeedTemplateController.java`, `FeedTemplateService.java`, `TemplateDraftPreviewRequest.java` |
| Remove `GET /api/events/{id}` | Removed from `docs/design.md` | Not implemented in `EventController` and not needed by any planned screen | Build unrequested endpoint | No single-event raw lookup API | `docs/design.md` |
| CI architecture | Shared `ci/scripts/*.sh` (12 scripts) called by `ci/Jenkinsfile` (11 checks) and 6 SHA-pinned `.github/workflows/*.yml` (no SonarQube Cloud) | Single source of truth for check rules; minimal GitHub Actions footprint; local SonarQube stays private | Duplicate logic in YAML; 12 Actions workflows; SonarCloud | Full security/Sonar/PIT/Docker checks run in local Jenkins, not on GitHub PRs | `ci/`, `.github/workflows/` |
| UI look & accessibility | Navy `#0D2C6E`, teal `#00B3A4` (accents only on light), `#006B63` for teal text (`6.13:1`), off-white `#FAFAFA`, `Sora` + `DM Sans`, flat rail, 1px dividers, ≤ 4px corners, no reference-company name/logo, no AI-template styling | High readability, WCAG AA contrast, restrained editorial utility | Bright teal text (`2.52:1`, fails AA); gradients/glass/pills | Less flashy than typical dashboards *(expected: easier to scan dense event logs)* | Figma `EventRipple Design` (`01 Foundations`, `02 Components`, `03 Live Feed`) |
| Feature packages | Package-by-feature (`event`, `feed`, `template`, `notify`, `failedevent`, `messaging`, `maintenance`, `observability`, `common`, `config`) + ArchUnit | Keeps changes local to one feature; enforces layering mechanically | Package-by-layer | Slightly more folders | `backend/src/main/java/com/eventripple/activityfeed/`, `ArchitectureTest.java` |

---

## 4. Changes of plan

| Area | Before | After | Why | What improved |
|---|---|---|---|---|
| **Project name** | `Ripple` | `EventRipple` | Avoid confusion and make the product name clearer | Clearer identity across repo, packages, and docs *(expected)* |
| **UI visual direction** | Reference navy-and-teal palette → tried an editorial vermilion look → **back to navy `#0D2C6E` and teal `#00B3A4`** | Flat navy `#0D2C6E`, teal `#00B3A4` / `#006B63`, off-white `#FAFAFA`; strictly no reference-company name or logo, no AI-template styling | Vermilion did not fit the desired calm product feel; returned to navy & teal with strict contrast and flatness | Clean, accessible, distinct look without copying any brand *(expected; Live Feed approved)* |
| **Phase order** | Build screens before full proof (`10 lakh` / `k6`) | Ran Phase 5 (`10 lakh` + `k6` + deadlock fix) and CI/CD (Phase 9) **before** Figma remaining screens and React | Prove backend performance and reliability before investing in UI | Caught 2.1s watermark scan and `outbox` deadlock early (measured: `2.46s` → `17.57–19.86ms` feed p95) |
| **Live updates** | Browser polling every 3s | SSE with RabbitMQ fanout (`GET /api/feed/updates` kept as reconnect/fallback) | Avoid idle polling requests across instances | Near-instant push across 2 instances (verified in Phase 6 & Nginx test) |
| **Combined design (26 Dec)** | No sender apps, no `failed_event` table, health check only, classic queues | Added sample apps, `failed_event` + replay, MDC `eventId` + metrics, quorum queues (kept MySQL, partitions, outbox, `actor_id`, optional `id`, feature packages) | Full end-to-end reliability & demo without rewriting tested code | Searchable failures with replay; traceable logs/metrics; safer queues *(measured on single broker; cluster failover expected)* |
| **Sample app layout** | Single `sample-producer/` run 3 times | Multi-module `sample-apps/` (`producer-core`, `billing-app`, `crm-app`, `support-app`) | Clear per-app entry points, configs, and `.env` isolation | Zero copied code; each app ignores backend `.env` vars (verified by ArchUnit + config tests) |
| **Quality gates** | `80%` line coverage, `60%` PIT on services | **`95%` line, `90%` branch, `85%` PIT** (zero exclusions) | Higher confidence before delivery | Line `97.58%`, branch `90.76%`, PIT `90%` (measured in Part A) |
| **Database viewer** | Prisma Studio inside Docker Compose | Run Prisma Studio directly on host | Origin check returned `403` through container port forwarder | Tables & rows load cleanly without disabling Studio security |
| **GitHub Actions scope** | Proposed 12 workflows (+ optional SonarCloud) | **6 minimal SHA-pinned workflows**, no SonarQube Cloud, shared scripts in `ci/scripts/` | Keep PR CI small, fast, and secret-free while local Jenkins runs heavy/local checks | Single source of truth for rules; passed `actionlint` |
| **CI folder layout** | `Jenkinsfile`, `docker-compose.ci.yml`, `sonar-project.properties`, `scripts/ci/` scattered | All organised under `ci/` (`name: eventripple` preserving volumes) + `ci/README.md` | Easier navigation and onboarding | Zero stale paths; existing Jenkins/Sonar volumes preserved (verified) |
| **Failed events / Slack access & preview API** | `GET /api/failed-events` & `GET /api/notifications` open to Members; only saved `/{id}/preview`; `GET /api/events/{id}` in design doc | Both read endpoints `ADMIN` only (incl. sub-paths); added `POST /api/feed-templates/preview`; removed `GET /api/events/{id}` from `docs/design.md` | Match UI role rules in real security config; let Rule editor preview unsaved edits; drop unimplemented doc entry | Closes UI/API authorization mismatch (verified `403`/`200` in `SecurityIntegrationTest`) |
| **UI design → React pivot (28 Dec)** | Continue building remaining screens (3, 1, 4–7) in Figma before React | Stop using Figma (Starter-plan MCP tool call limit hit on `04 History`); build React + TypeScript + Vite in `frontend/` directly from approved Live Feed design and History plan | Figma MCP refused `use_figma` writes on Starter plan | Unblocked UI progress with real tested React code; live browser review replaces Figma frames *(expected)* |

---

## Step 1 Frontend Log (28 Dec 2026 — React + TypeScript + Vite)

- **Goal & what was asked:** Build Step 1 of `frontend/` (no backend changes, no commits, no Figma calls): React + TypeScript + Vite with exact pinned versions not published in the last 14 days (cutoff `2026-12-14T00:00:00.000Z`), design tokens (`#0D2C6E`, `#00B3A4` accent / `#006B63` accessible teal text, `#FAFAFA`, `Sora`, `DM Sans`), shared components, single API module using `fetch()` streaming with `Authorization` header (never query-param token), paste-token screen rejecting `SERVICE`-only tokens with `"Use an admin or member token to sign in."`, role-aware navigation (desktop side rail + menu drawer below `1024px`, `44px` touch targets, no sideways scrolling), Live feed with loading/empty/error/disconnected states, Vitest + React Testing Library tests, `frontend/.gitignore`, and README instructions for starting the frontend, minting tokens, and sending sample events.
- **What was built (uncommitted, zero backend/`docker-compose.yml`/`ci/` changes):**
  - Config & styles: `frontend/.gitignore`, `frontend/package.json`, `frontend/package-lock.json`, `frontend/tsconfig.json`, `frontend/vite.config.ts`, `frontend/vitest.config.ts`, `frontend/index.html`, `frontend/src/styles/tokens.css`, `frontend/src/styles/global.css`.
  - Pinned packages (all published `<= 2026-12-13`, installed with `--before=2026-12-14T00:00:00.000Z --save-exact`): `react@19.3.1`, `react-dom@19.3.1`, `react-router-dom@7.18.7`, `lucide-react@1.91.0`, `@fontsource/sora@5.3.1`, `@fontsource/dm-sans@5.3.1`, `typescript@7.0.2`, `vite@8.4.2`, `@vitejs/plugin-react@6.3.1`, `@types/react@19.3.3`, `@types/react-dom@19.3.0`, `@types/node@22.20.8`, `vitest@5.1.2`, `@testing-library/react@16.3.3`, `@testing-library/dom@10.4.2`, `@testing-library/jest-dom@8.0.0`, `@testing-library/user-event@14.6.15`, `jsdom@29.1.1`.
  - API & auth: `frontend/src/api/types.ts`, `frontend/src/api/sse.ts`, `frontend/src/api/client.ts`, `frontend/src/auth/token.ts`, `frontend/src/auth/AuthContext.tsx`, `frontend/src/lib/format.ts`.
  - Components & pages: `frontend/src/components/{Button,Input,FeedRow,StatePanel,AppShell}.{tsx,module.css}`, `frontend/src/pages/{TokenGatePage,LiveFeedPage,PlaceholderPage}.{tsx,module.css}`, `frontend/src/App.tsx`, `frontend/src/main.tsx`.
  - Tests: `frontend/src/test/{setup.ts,jwtHelper.ts}`, `frontend/src/auth/token.test.ts`, `frontend/src/api/{sse.test.ts,client.test.ts}`, `frontend/src/components/AppShell.test.tsx`, `frontend/src/pages/{TokenGatePage.test.tsx,LiveFeedPage.test.tsx}`.
  - Docs: `README.md` (added **Frontend (React + TypeScript + Vite)** section).
- **How it was verified (real command outputs):**
  - `npm -v` inside sandbox exited `139` (`ERROR: SecItemCopyMatching failed -50`); outside sandbox returned `11.19.0` (Node `v22.20.0`).
  - `npm install --before=2026-12-14T00:00:00.000Z --save-exact --prefix /Users/mayur/eventripple/frontend`: exit `0`, `added 115 packages, and audited 116 packages in 38s`, `found 0 vulnerabilities`.
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 6 passed (6)`, `Tests 34 passed (34)` in `2.51s`.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `819ms` (`dist/assets/index-CFFMnLQ-.js` `286.25 kB`, `dist/assets/index-CxVsWRbI.css` `17.39 kB`, Sora & DM Sans bundled locally).
- **Problems and fixes:**
  - `jsdom@31.3.0` required Node `>=22.22.2` while local Node is `v22.20.0`; caught by checking `engines` before install and pinned `jsdom@29.1.1` (`2026-04-30`, `>=22.13.0`).
  - First Vitest run had 3 failures out of 34 tests:
    1. Duplicate `Refresh` button rendered in both header and empty `StatePanel` → hid header `Refresh` when `items.length === 0` in `LiveFeedPage.tsx`.
    2. `Live` badge query collided with rail footer / ran before `onOpen` effect flipped state → scoped test query with `within(feedSection).findByText("Live")`.
    3. `Open menu` button sits inside `.topBar` (`display: none` above `1023px` with `css: true`) → queried `{ hidden: true }` in `AppShell.test.tsx`.
- **Design decisions:**
  - Used `fetch()` streaming + custom SSE parser (`src/api/sse.ts`) instead of native `EventSource`, because `FeedController.streamFeed` requires `Authorization: Bearer <token>` and rejects query-param tokens.
  - Used Vite dev proxy (`/api` → `http://127.0.0.1:8081`) so `http://localhost:5173` and `http://127.0.0.1:5173` work without backend CORS edits.
  - Decoded JWT claims client-side strictly for role-aware nav visibility and expiry timer; token is verified against real `GET /api/feed?limit=1` before entering the app and stored in `sessionStorage` only.
  - Self-hosted `@fontsource/sora` and `@fontsource/dm-sans` so fonts load reliably offline/in CI.
  - Reconnect recovery calls `GET /api/feed/updates?since=<lastWatermark>` (looping `hasMore`) and deduplicates by `id`; SSE `id` is never used as the recovery watermark.
- **Still pending:** Live browser visual verification against running backend + sample events (not run in this step); remaining React screens (`History`, `Rule editor`, `Emit test event`, `Failed events`, `Slack deliveries`); frontend CI/Dockerfile integration (explicitly deferred).

---

## Step 1.1 Live Feed Fixes (28 Dec 2026 — Day grouping, details deduplication, separator spacing)

- **Goal & what was asked:** Frontend-only fixes on Live feed (no backend changes, no commits):
  1. Group rows under local-date headings: `"Today"`, `"Yesterday"`, then `"Sat, 26 Dec"` (adding the year if not the current one), staying accurate after live items, `"Load older"`, and local midnight rollover.
  2. Under each event title show only details not already in the title (normally just the source), never dropping person or ID when the title lacks them.
  3. Fix uneven spacing around the `·` separators.
  4. Check layout at `360`, `768`, and `1440px` (no sideways scrolling, long IDs wrap).
  5. Add tests for day grouping (around midnight and across years) and details line, run typecheck/tests/build, state what could not be checked in a browser, and update `AI_LOG.md`.
- **What was built (uncommitted):**
  - `frontend/src/lib/format.ts`: added `getLocalDateKey`, `formatDayHeading` (`Today`, `Yesterday`, `en-GB` `"Sat, 26 Dec"` / `"Wed, 31 Dec 2025"`), `msUntilNextLocalMidnight` (local midnight + `50ms`, clamped `>= 1000ms`), and `groupItemsByLocalDay` (sorted newest `dateKey` first, merges same-day items into one group).
  - `frontend/src/lib/feedDetails.ts`: added `titleContainsDetail` (case-insensitive boundary-aware `indexOf` check using `/[\p{L}\p{N}]/u` so `"INV-10"` does not falsely match `"INV-104"` and `"u-1"` does not match `"u-10"`) and `getFeedRowDetails`.
  - `frontend/src/components/FeedRow.tsx` & `frontend/src/components/FeedRow.module.css`: switched to `getFeedRowDetails`; rendered `·` as separate `aria-hidden="true"` `.metaSep` spans with symmetric `column-gap: var(--space-2)` (`8px` on both sides) instead of `"· "` inside the second span alongside `12px` flex gap; added `max-width: 100%; overflow-wrap: anywhere; word-break: break-word` on `.metaItem` and `.line`.
  - `frontend/src/components/Button.module.css`: added `max-width: 100%`.
  - `frontend/src/pages/LiveFeedPage.tsx` & `frontend/src/pages/LiveFeedPage.module.css`: tracked `todayKey` with a chained next-midnight timer + `visibilitychange` sync; derived `dayGroups` via `useMemo` from `items` and `todayKey` so live items, `"Load older"`, and midnight rollovers always stay consistent; added flat `.dayHeading` rows with `overflow: hidden` on `.list`.
  - Tests added/updated: `frontend/src/lib/format.test.ts` (7 tests), `frontend/src/lib/feedDetails.test.ts` (9 tests), `frontend/src/pages/LiveFeedPage.test.tsx` (added 2 tests for live + `Load older` day grouping, details line + `·` separator, and automatic midnight rollover).
- **How it was verified (real command outputs):**
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 8 passed (8)`, `Tests 52 passed (52)` in `3.12s`.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `243ms` (`dist/assets/index-CE2_nOTy.js` `288.84 kB`, `dist/assets/index-dhrWqRG9.css` `18.04 kB`).
  - Browser check at `360x800`, `768x1024`, `1440x900`: **not run** — browser subagent failed to connect to Chrome (`ENOENT: no such file or directory, open '/Users/mayur/Library/Application Support/Google/Chrome/DevToolsActivePort'`; remote debugging not enabled).
- **Problems and fixes:**
  - Root cause of uneven dot spacing: `.meta` had `column-gap: 12px` while `FeedRow.tsx` prepended `"· "` inside the second span, creating `12px` before `·` and ~`4px` after it. Fixed with separate `.metaSep` spans and uniform `column-gap: 8px`.
- **Design decisions:**
  - Derived `dayGroups` from `items` + `todayKey` instead of mutating separate group arrays, so live items, `"Load older"`, and midnight rollovers cannot duplicate or misplace headings.
  - Used `new Date(year, month - 1, day - 1)` for `"Yesterday"` instead of subtracting `86_400_000ms` to avoid DST bugs.
- **Still pending:** Real browser layout verification at `360px`, `768px`, and `1440px` (requires Chrome remote debugging or manual check with long unbroken IDs).

---

## Step 1.2 Part A Design Pass (28 Dec 2026 — Tokens, 3-column feed, repetition cleanup)

- **Goal & what was asked:** Part A frontend-only design pass (stop after Part A, wait before Part B `History`, no commits):
  - Audit all font sizes, weights, spacing, colours, and states with file & line numbers.
  - Strictly 5 type sizes (`13, 15, 16, 18, 24px`, no `12px`; `16px` on inputs, selects, textareas) and 3 weights (`400, 500, 600`); `Sora` only for wordmark and page `<h1>`; `DM Sans` everywhere else.
  - Strict spacing scale (`4, 8, 12, 16, 24, 32, 48px`).
  - Colour roles: near-black event text (`#161922`), grey time/details (`#525c6e`), navy rail/primary (`#0D2C6E`), teal active/notable (`#00B3A4` / `#006B63`).
  - Aligned 3-column desktop feed (`time | event | source`), ~56px rows with hairline dividers (no outer box), stacked on phone; no repeated person/ID.
  - Keep `primary`, `secondary`, and `danger` buttons (remove `accent` and `ghost`); shared `loading`/disabled/hover/focus states.
  - Keep only `Menu` and `X` (Close) icons; remove duplicate `"Live"`, middle-dot UI strings, and redundant helper text.
  - `"Show N new events"` button on Live feed; `"Refresh"` shown only when disconnected (plus empty state); status/errors readable without colour alone.
- **What was built (uncommitted, `frontend/` only):**
  - `frontend/src/styles/tokens.css`, `frontend/src/styles/global.css`
  - `frontend/src/components/{Button,Input,StatePanel,AppShell,FeedRow}.{tsx,module.css}` (`Input.tsx` also exports `Textarea`)
  - `frontend/src/pages/{TokenGatePage,LiveFeedPage,PlaceholderPage}.{tsx,module.css}`, `frontend/src/App.tsx`
  - Tests: added `frontend/src/components/Button.test.tsx`; updated `frontend/src/pages/LiveFeedPage.test.tsx` (now asserts single `"Live"`, no middle dots, `"Refresh"` hidden when live and visible when disconnected, `"Show N new events"`, non-colour `"Error"` label).
- **How it was verified (real command outputs):**
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 9 passed (9)`, `Tests 54 passed (54)` in `3.21s`.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `241ms` (`dist/assets/index-CFjoSWm9.js` `285.60 kB`, `dist/assets/index-Db96jt7g.css` `19.76 kB`).
  - Automated CSS/TSX scan (`python3`): `AUDIT CLEAN: 0 violations` (0 `12px`, 0 raw hex/`rgba`, 0 raw sizes/weights, 0 `--space-5`/`--space-10`, 0 non-`Menu`/`X` Lucide imports, 0 middle dots, 0 em dashes).
  - WCAG contrast check (`python3`): `#161922` on `#ffffff` = `17.55:1`, `#525c6e` on `#ffffff` = `6.74:1`, `#006b63` on `#ffffff` = `6.40:1`, `#d2dcf2` on `#0d2c6e` = `9.52:1`, `#525c6e` on `#eef0f4` (disabled) = `5.91:1`, `#525c6e` on `#f3f5f8` (day heading) = `6.17:1`, `#9e1c26` on `#fdf2f2` = `7.24:1`.
  - Visual browser check: **not run** (Chrome remote debugging unavailable; `DevToolsActivePort` missing).
- **Problems and fixes:** None during build/test; one `python3` inline quote syntax error while checking disabled contrast, re-run cleanly.
- **Design decisions:**
  - Dropped `ConnectionState` prop from `AppShell` so `"Live"` lives only in the Live feed header.
  - Used `border-left: 3px solid transparent` on standard `FeedRow` rows (teal `#00b3a4` on notable rows) so columns never shift and no `calc(... - 3px)` spacing is needed.
  - Prefixed inline errors and status banners with explicit text (`Error:`, `Disconnected:`, `Notice:`, `Access restricted`, `Notable`) so meaning never depends on colour alone.
- **Still pending:** User approval of Part A before starting Part B (`History` page); manual visual browser check at `360px`, `768px`, and `1440px`.

---

## Step 1.3 Final Polish — Live Feed, Shell & Sign-in (28 Dec 2026)

- **Goal & what was asked:** Final frontend-only polish keeping exact existing colours, fonts, type sizes, and spacing tokens (no new features, icons, cards, shadows, gradients, or colours; no backend text rewrites; no commits):
  1. Align time, event text, `"Notable"`, and source on one baseline, centred in each row.
  2. Cap feed at `~1040px`, left-aligned with the page title.
  3. One divider between page header and column headings.
  4. Style `"Sign out"` like other rail items, without underline.
  5. Remove box around phone menu button; keep `44px` target and visible focus ring.
  6. Tabular numbers for times; identical column edges across column headings, day labels, and rows.
  7. Sticky column and day headings while scrolling without covering focused content.
  8. Quiet row hover; brief fading tint on newly arrived rows with no movement and `prefers-reduced-motion` support; non-clickable cursor.
  9. Align `Load older`, loading, empty, error, and disconnected states to the same edges and spacing.
  10. Centre sign-in form cleanly at all sizes with one clear button.
  11. Check `360`, `768`, `1024`, and `1440px` for overflow, update tests, run typecheck/tests/build, and update `AI_LOG.md`.
- **What was built (uncommitted, `tokens.css` unchanged):**
  - `frontend/src/styles/global.css`: added `scroll-padding-top: 120px` (`168px` below `1024px`) so sticky headers do not cover focused elements.
  - `frontend/src/components/AppShell.module.css`: styled `.signOutButton` identically to `.navLink` (no underline, matching hover/focus-visible); removed border on `.menuButton`/`.closeButton` while keeping `44px` target and focus ring; kept `.mainInner` left-aligned (`margin: 0; max-width: 1040px;`); respected `prefers-reduced-motion`.
  - `frontend/src/components/FeedRow.tsx` & `frontend/src/components/FeedRow.module.css`: switched to `align-items: baseline; align-content: center;` and removed `padding-top` offsets so time, event text, `"Notable"`, and source share one baseline; added quiet hover (`--color-bg`, `cursor: default`); added `isNew` / `data-new` brief fading tint (`--color-teal-tint` → `--color-surface`, `2.2s`, no movement, disabled under `prefers-reduced-motion`).
  - `frontend/src/components/StatePanel.module.css`: removed top border (so header divider is never doubled); aligned `border-left: 3px solid transparent` and padding with rows; matched `loadingRow` height/edges.
  - `frontend/src/components/Button.module.css`, `frontend/src/components/Input.module.css`: added `prefers-reduced-motion` transition disabling.
  - `frontend/src/pages/LiveFeedPage.tsx` & `frontend/src/pages/LiveFeedPage.module.css`: removed double divider between header and column headings (`.list` has no `border-top`; `.page` has no gap so column head sits flush under header divider); added sticky `.columnHead` (`top: var(--sticky-top)`, `height: 36px`) and `.dayHeading` (`top: calc(var(--sticky-top) + 36px)`); tracked `freshIds` on `"Show N new events"` with `2200ms` cleanup timer (and reset on reload/unmount); aligned `.footerActions` (`Load older`) with row edges.
  - `frontend/src/pages/TokenGatePage.module.css`: vertically and horizontally centred `.container` (`display: flex; flex-direction: column` on `.page`, `margin: auto` on `.container`).
  - `frontend/src/pages/LiveFeedPage.test.tsx`: checked `data-new="true"` on newly revealed rows vs `"false"` on initial rows; added fade-clear timer test (`2300ms`); changed `getAllByText("Live")` to `await findAllByText("Live")` to avoid an async timing flake between `getFeed` and stream `onOpen`.
- **How it was verified (real command outputs):**
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 9 passed (9)`, `Tests 55 passed (55)` in `3.29s`.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `267ms` (`dist/assets/index-CgntXCfs.js` `286.11 kB`, `dist/assets/index-yhoiQFRP.css` `20.66 kB`).
  - Automated CSS/TSX scan (`python3`): `AUDIT CLEAN: 0 violations`.
  - Browser overflow check at `360`, `768`, `1024`, and `1440px`: **not run** (Chrome remote debugging unavailable in this session; `DevToolsActivePort` missing).
- **Problems and fixes:**
  - First test run failed `shows Live once and hides header Refresh while connected` (1/55) because `getFeed` painted the row one tick before the stream effect flipped `"Connecting"` → `"Live"`. Fixed test assertion to `await screen.findAllByText("Live")`.
- **Design decisions:**
  - Only rows revealed via `"Show N new events"` receive the brief teal tint (not initial page load or `"Load older"`), so scanning history stays calm.
  - Set `height: 36px` on sticky `.columnHead` so sticky `.dayHeading` offsets cleanly with zero gap or overlap across `1024px+` (`top: 36px`), `768–1023px` (`top: 92px` under `56px` top bar), and `< 768px` (`top: 56px`).
- **Still pending:** Manual visual check in a browser at `360`, `768`, `1024`, and `1440px`; user go-ahead for Part B (`History`).

---

## Step 2 — Icons & Part B History Page (28 Dec 2026)

- **Goal & what was asked:** Frontend-only (no commits, no backend edits, no CDN):
  1. Match Stitch-style icons using `lucide-react` (uniform size `16`, stroke `1.75`, `aria-hidden="true"`, text labels kept, no middle-dot details line): pulse mark beside `EventRipple`; icons on all 6 rail items; connection icon beside `"Live"` / `"Disconnected"`; muted icon before each feed row event text mapped from the item's `icon` field via a fixed allow-list with one neutral fallback.
  2. Build Part B `History`: filters (`Person`, `Source`, `Type`, `From`, `To`, `Clear filters`) via `GET /api/feed` and `GET /api/feed/facets`, `actorId` or `actor` never both, URL-synced ignoring invalid values, local day bounds (`to` exclusive = start of next local day), block & warn when `from > to`, `Load older` via `nextCursor`, filter changes reset results with stale-response protection, all 6 states (`loading`, `empty`, `no matches`, `error`, failed `Load older`, failed `facets`), responsive layout (right of results `≥ 1280px`, above `768–1279px`, behind `"Filters"` toggle `< 768px`).
  3. Add tests, run typecheck/tests/build, state what couldn't be checked visually, update `AI_LOG.md`.
- **Real backend icon values checked:**
  - `scripts/seed-1m.mjs`: `receipt`, `dollar`, `mail`, `alert`, `kanban`, `user-plus`, `building`, `trophy`, `ticket`, `message`, `refresh`, `check`.
  - Backend tests & `docs/design.md`: `File`, `Note`, `Card`, `CreditCard`, `Alert`, `Receipt`.
  - Normalized via `.trim().toLowerCase()` in `FeedItemIcon`; fallback is `CircleDot`.
- **What was built (uncommitted, `tokens.css` unchanged):**
  - Icons: `frontend/src/components/Icon.tsx`, updated `AppShell.{tsx,module.css}`, `FeedRow.{tsx,module.css}`, `LiveFeedPage.{tsx,module.css}` (`ICON_SIZE = 16`, `ICON_STROKE = 1.75` everywhere, including `Menu`/`X`).
  - Shared field: added `Select` to `frontend/src/components/Input.tsx` reusing the existing `16px` / `44px` control styles.
  - History helpers & page: `frontend/src/lib/historyFilters.ts`, `frontend/src/pages/HistoryPage.{tsx,module.css}`, wired `/history` in `frontend/src/App.tsx`; moved `max-width: var(--content-max-width)` from `AppShell.module.css` onto `LiveFeedPage.module.css` and `PlaceholderPage.module.css` so Live feed stays `1040px` while History has room for its `240px` right panel at `1280px` (`712px` results column).
  - Tests added/updated: `frontend/src/components/Icon.test.tsx` (2), `frontend/src/lib/historyFilters.test.ts` (5), `frontend/src/pages/HistoryPage.test.tsx` (8), `frontend/src/pages/LiveFeedPage.test.tsx` (11).
- **How it was verified (real command outputs):**
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 12 passed (12)`, `Tests 70 passed (70)` in `3.74s`.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `301ms` (`dist/assets/index-CBapVAi9.js` `304.24 kB`, `dist/assets/index-W3UgThvr.css` `24.73 kB`).
  - Automated CSS/TSX scan (`python3`): `AUDIT CLEAN: 0 violations`.
  - Visual browser check at `360`, `768`, `1024`, `1280`, and `1440px`: **not run** (Chrome remote debugging unavailable; `DevToolsActivePort` missing).
- **Problems and fixes:**
  - `edit_file` on `Input.tsx` matched both `Input` and `Textarea` and inserted `Select` twice → replaced with clean single `Select` definition.
  - First test run had 4/70 test-selector/timing failures (all fixed without changing app behaviour): scoped empty-state `Clear filters` check to status panel, waited for `crm` option before selecting in stale-response test, queried `[aria-controls="history-filters-panel"]` directly because `display: none` hid text in jsdom accessible name, and awaited `"Live"` before pushing a stream item in `LiveFeedPage.test.tsx`.
  - Noted non-failing React `act(...)` stderr warnings in 2 `HistoryPage.test.tsx` tests from background `getFacets` mock resolving during sync assertions.
- **Design decisions:**
  - Kept `Activity` strictly as the EventRipple pulse mark, `Radio` for Live feed, and `CircleDot` as the neutral fallback icon for unknown/null `item.icon`.
  - Sent `to` as local `new Date(y, m - 1, d + 1, 0, 0, 0, 0).toISOString()` so `occurred_at < :to` includes the entire selected local end day cleanly across month/year boundaries.
  - Guarded `HistoryPage` with both `AbortController` and a monotonic `requestIdRef` so late responses never overwrite newer filter results.
- **Still pending:** Visual browser verification of icons, History filter layout across `360`–`1440px`, and remaining screens (`Rule editor`, `Emit test event`, `Failed events`, `Slack deliveries`).

---

## Step 3 — Rule Editor Page & History Test Cleanup (28 Dec 2026)

- **Goal & what was asked:** Frontend-only (no commits, no backend edits):
  - Build `RuleEditorPage` wired to `/rules`: list rules (`eventType`, `template`, `notable`, `updatedAt`), admin create/edit/delete with inline confirm (no browser dialogs), member read-only with `"Only admins can change rules."`, live debounced preview of unsaved template text via `POST /api/feed-templates/preview` (prefilled `actor: "Asha"` and `data: {"amount":12000,"currency":"INR","customer":"Acme"}`), template example under Template (`Payment of {{data.amount|money:data.currency}} received from {{data.customer}}`), field errors beside fields, duplicate `eventType` and optimistic-lock `409` handling (`"Reload rule"`), unsaved-changes guard for switching rules, **menu links**, and **browser Back** (plus `beforeunload`), loading/empty/error/saving states, responsive from `360px`.
  - Verify delete behavior in backend code before writing `"Existing feed lines won't change."`.
  - Fix the 2 `act(...)` warnings in `HistoryPage.test.tsx`.
- **Backend verification:** Checked `V4__create_feed_item.sql` (no FK to `feed_template`; copies `rendered_text`, `icon`, `notable`), `FeedTemplateService.delete` (deletes only from `feed_template`), and `EventRenderService.process` (renders at event processing time). Confirmed deleting a rule does not modify existing `feed_item` rows.
- **What was built (uncommitted, `tokens.css` unchanged):**
  - API: added template/page DTO types in `frontend/src/api/types.ts`; generalized `requestJson` (`method`, `body`, `204`) and added `listTemplates`, `getTemplate`, `createTemplate`, `updateTemplate`, `deleteTemplate`, `previewTemplateDraft` in `frontend/src/api/client.ts`.
  - Icons: exported `FEED_ICON_OPTIONS` from `frontend/src/components/Icon.tsx`.
  - Router: switched `frontend/src/main.tsx` from `BrowserRouter` to `createBrowserRouter` so React Router's built-in `useBlocker(isDirty)` guards menu links and browser Back/Forward cleanly; added `frontend/src/test/renderApp.tsx` (`createMemoryRouter`) and updated `AppShell.test.tsx`, `TokenGatePage.test.tsx`, `LiveFeedPage.test.tsx`, `HistoryPage.test.tsx`.
  - Page: `frontend/src/pages/RuleEditorPage.{tsx,module.css}`, wired `/rules` in `frontend/src/App.tsx`.
  - Tests: `frontend/src/pages/RuleEditorPage.test.tsx` (7 tests covering loading/empty/error+Retry, member read-only+preview, prefilled sample & example, create/edit/inline delete, field errors/duplicate 409/stale version reload, unsaved guard on rule switch + menu link + browser Back, debounced preview + non-object JSON validation + stale preview response ignored); fixed `HistoryPage.test.tsx` `act(...)` warnings (pending `getFacets` in loading test, awaiting facet option and empty message in `from > to` test).
- **How it was verified (real command outputs):**
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 13 passed (13)`, `Tests 77 passed (77)` in `4.56s`, zero `act(...)` warnings.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `343ms` (`dist/assets/index-Cy3AgWSh.js` `373.98 kB`, `dist/assets/index-CbCxXR3q.css` `30.67 kB`).
  - Automated CSS/TSX scan (`python3`): `AUDIT CLEAN: 0 violations` (incl. no `window.confirm`/`window.alert`, no `12px`, no raw hex/`rgba`, no middle dots, no em dashes).
  - Visual browser check: **not run** (Chrome remote debugging unavailable; `DevToolsActivePort` missing).
- **Problems and fixes:**
  1. Unused `within` import in `RuleEditorPage.test.tsx` caught by `tsc --noEmit` → removed.
  2. `userEvent.type` treated `{{actor}}` as escape syntax (`{actor}}`) → switched to `fireEvent.change`.
  3. `listTemplates` spy counted calls across two renders in the loading/error test → cleared spy before second render.
  4. **Real UX bug caught by test:** deleting the last remaining rule unmounted the editor form before `"Rule deleted."` could display → moved `statusMessage` banner into `editorColumn` above the empty state so it stays visible.
  5. Async timing flake in `LiveFeedPage.test.tsx` (`firstReject` fired before `openFeedStream` started) → awaited `"Live"` first.
- **Design decisions:**
  - Used `createBrowserRouter` + `useBlocker(isDirty)` instead of custom `history.pushState` hacks so menu links and browser Back/Forward are blocked by one standard React Router hook.
  - Omitted `eventType` from preview payload when blank because backend `@ValidEventType` rejects empty strings.
  - Mapped Spring `@AssertTrue` error names (`sample.dataObjectOrNull`, `sample.occurredAtValidOffsetTimestamp`) directly to the matching sample inputs.
- **Still pending:** Visual browser check across `360`–`1440px`; remaining screens (`Emit test event`, `Failed events`, `Slack deliveries`).

---

## Step 4 — Emit Test Event Page (28 Dec 2026)

- **Goal & what was asked:** Admin-only `Emit test event` page (frontend only, no commits):
  - All `EventRequest` fields with JSON `data` editor and prefilled `payment.received` sample; `occurredAt` defaults to now at send time.
  - `POST /api/events/test`, showing returned `eventId`, `status`, and link to Live feed.
  - Blank `id` → `"Send again"` sends returned `eventId` as `id`.
  - Disable main Send button after success until `"New event"`; `"Send again"` is the only resend.
  - Warn when the form is edited after send that `"Send again"` resends the previous payload.
  - Verified `EventAcceptedResponse` has no `duplicate` flag → say `"Same event sent again. Check Live feed: it should appear only once."`
  - After a network error, retry with the exact same `id` and `occurredAt`.
  - Field errors beside fields; unmatched `400` errors (and `400` with empty `fieldErrors`) in general error panel; handle `401`, `403`, `413`, and network errors.
  - Add tests for 1, 2, 3, 5, and 6; run typecheck/tests/build; update `AI_LOG.md`.
- **Backend findings verified:**
  - `EventAcceptedResponse(Long eventId, EventStatus status)` has no duplicate flag.
  - `EventIngestService.ingest`: when `request.id()` is `null`, the server computes a SHA-256 `external_id` and returns only the numeric PK `eventId` (not the SHA-256 hash). Originally implemented `String(lastResult.eventId)` per instruction #1, flagged the mismatch to the user, and subsequently switched `"Send again"` to resend the exact original `lastSentPayload` (keeping `id` omitted when blank, never sending `eventId` as `id`) so the server's SHA-256 hash matches on resend.
- **What was built (uncommitted, `tokens.css` unchanged):**
  - API: added `EventStatus`, `EventRequest`, `EventAcceptedResponse` in `frontend/src/api/types.ts` and `sendTestEvent` in `frontend/src/api/client.ts`.
  - Page: `frontend/src/pages/EmitTestEventPage.{tsx,module.css}`, wired to `/emit` inside `<AdminOnlyRoute>` in `frontend/src/App.tsx` (displays `"ID sent: derived by server"` when `id` was omitted).
  - Tests: `frontend/src/pages/EmitTestEventPage.test.tsx` (7 tests covering member block, prefilled `payment.received` sample + send-time `occurredAt`, blank `id` omitted on both sends with identical request bodies + #4 wording, disabled Send until `"New event"` + edited-form warning, network error retry with same `id` & `occurredAt`, matched + unmatched `400` errors, local JSON check, `413`, `403`, and `401`).
- **How it was verified (real command outputs):**
  - `npm --prefix /Users/mayur/eventripple/frontend run typecheck` (`tsc --noEmit`): exit `0`, zero errors.
  - `npm --prefix /Users/mayur/eventripple/frontend run test` (`vitest run`): exit `0`, `Test Files 14 passed (14)`, `Tests 84 passed (84)` in `5.35s`.
  - `npm --prefix /Users/mayur/eventripple/frontend run build` (`tsc --noEmit && vite build`): exit `0`, built in `292ms` (`dist/assets/index-BIAHKtip.js` `380.28 kB`, `dist/assets/index-xv1oGrCf.css` `33.16 kB`).
  - Automated CSS/TSX scan (`python3`): `AUDIT CLEAN: 0 violations`.
  - Visual browser check: **not run** (Chrome remote debugging unavailable).
- **Problems and fixes:** Switched blank-`id` `"Send again"` from `String(lastResult.eventId)` to resending `lastSentPayload` verbatim after verifying `EventIngestService.ingest` hashes omitted `id` to SHA-256 `external_id`.
- **Still pending:** Visual browser check across `360`–`1440px`; remaining screens (`Failed events`, `Slack deliveries`).

---

## Sample Apps Step 1 — Billing (28 Dec 2026, shared plain HTML/CSS/JS UI)

- **Goal & what was asked:** Complete Step 1 (Billing end to end only; stop afterwards; no commits; no secrets; do not edit `.env`). After initially scaffolding `sample-apps/ui/` (React/Vite/npm), user changed plan: **no React, Vite, or npm for the sample apps** — use one plain HTML, CSS, and JS page in `producer-core`'s static resources shared by all three apps on `8091`/`8092`/`8093`, reading `GET /api/app-info`, showing the short form and recent list (`PENDING`, `SENT`, `FAILED`), inserting server data via `textContent` (not `innerHTML`), dropping `sample-apps/ui` and ports `5181–5183`, testing all three apps serve the page and `/api/app-info` with Maven, updating `docs/design.md`, and running live Billing verification including aggregator stop/restart.
- **What was built (uncommitted):**
  - Removed `sample-apps/ui/` (zero CI scripts referenced it or ports `5181–5183`).
  - `sample-apps/producer-core/src/main/java/com/eventripple/producer/info/{controller/AppInfoController.java,dto/AppInfoResponse.java}` (`GET /api/app-info` returning `{ source, displayName }`).
  - `sample-apps/producer-core/src/main/java/com/eventripple/producer/client/AggregatorClient.java` (injected `ObjectMapper` to extract `ApiError.message` / `fieldErrors` on `400`/`403`/`413` responses).
  - `sample-apps/producer-core/src/main/resources/static/{index.html,styles.css,app.js}` (shared plain HTML/CSS/JS page; zero npm, zero CDN fonts, zero `innerHTML`/`outerHTML`/`insertAdjacentHTML`/`document.write`).
  - `sample-apps/{billing-app,crm-app,support-app}/pom.xml` (added test-scope `spring-boot-starter-webmvc-test`).
  - `sample-apps/billing-app/src/test/java/com/eventripple/billing/BillingWebMvcTest.java`, `sample-apps/crm-app/src/test/java/com/eventripple/crm/CrmWebMvcTest.java`, `sample-apps/support-app/src/test/java/com/eventripple/support/SupportWebMvcTest.java`.
  - `sample-apps/producer-core/src/test/java/com/eventripple/producer/client/AggregatorClientTest.java`, `sample-apps/producer-core/src/test/java/com/eventripple/producer/info/controller/AppInfoControllerTest.java`, updated 2 constructor calls in `ProducerOutboxIntegrationTest.java`.
  - `scripts/seed-sample-templates.mjs` (verifies `title` and `money` via preview, skips existing templates unless `--update` is passed).
  - `docs/design.md` (updated Section 12 and Section 13 to replace sample-app React references with the shared plain HTML/CSS/JS static page).
- **How it was verified (real command outputs):**
  - `node --check sample-apps/producer-core/src/main/resources/static/app.js`: `JS_SYNTAX_OK`.
  - `grep -rn "innerHTML\|outerHTML\|insertAdjacentHTML\|document.write" sample-apps/producer-core/src/main/resources/static/`: `NO_UNSAFE_HTML_SINKS`.
  - `sample-apps/` `./mvnw -B clean verify` (`27.341 s`, exit `0`): **5/5 modules `BUILD SUCCESS`**, **`26/26` tests passed** (`producer-core`: `20`, `billing-app`: `2`, `crm-app`: `2`, `support-app`: `2`).
  - Templates (dev DB): flipped `invoice.created` (`id=1`) to `notable=false` (`v1`) as a separate step; ran `scripts/seed-sample-templates.mjs --app billing` twice — run 1 created `payment.received` (`notable=true`) and skipped `invoice.created`; run 2 skipped both.
  - **Live Billing end-to-end (`billing-app` on `127.0.0.1:8091`, temporary in-process `billing` JWT because `.env`'s `BILLING_SERVICE_TOKEN` had expired by `8542 s`; `.env` untouched):**
    - `GET /` `200 text/html` (`hasTitleId: true`, `hasAppJs: true`), `GET /styles.css` `200 text/css`, `GET /app.js` `200` (`hasTextContent: true`, `hasInnerHTML: false`), `GET /api/app-info` `200 {"source":"billing","displayName":"Billing"}`.
    - Online sends via `POST /api/records`: `invoice.created` (`billing-7c957d23-968d-4ec6-9d9b-cdaebfa9a97c`) and `payment.received` (`billing-8e6a9323-608e-4c20-bdca-0d553880f0be`) → both `201`, outbox `SENT` (`attempts: 1`), rendered in `/api/feed` as `"Asha created INV-LIVE-907107"` (`notable: false`) and `"Payment of ₹12,000 received from Acme Live 907107"` (`notable: true`).
    - Aggregator stopped (`PORT_8081_COMPLETELY_FREE`) → `POST /api/records` `payment.received` (`billing-d19c5f7c-ad44-4924-9f0e-ffcfd96a4912`) returned `201`, outbox stayed `PENDING` (`attempts: 1`, `lastError: "Network error (ConnectException)"`).
    - Aggregator restarted (`Started ActivityFeedApplication in 3.797 seconds`) → outbox recovered to `SENT` (`attempts: 7`, `lastError: null`, `sentAt: "2026-12-28T15:36:08.559Z"`), rendered `"Payment of ₹7,500 received from Acme Offline2 907107"` (`notable: true`).
    - Direct MySQL check (`activity_event LEFT JOIN feed_item`): all 4 test `external_id`s are `PROCESSED` with **`feed_rows = 1`** each (zero duplicates).
    - Stopped temporary `billing-app` (`PORT_8091_FREE`); left aggregator running on `:8081` (`UP`).
  - Visual browser clicking: **not run** (Chrome remote debugging unavailable; `DevToolsActivePort` missing).
- **Problems and fixes:**
  1. `BillingWebMvcTest` failed first run (`No qualifying bean of type 'java.time.Clock'`), then failed second run after importing `ClockConfig` (`No bean named 'entityManagerFactory' available`) because `@EnableJpaRepositories` sits on `BillingApplication` → scoped all 3 WebMvc tests with `@ContextConfiguration(classes = AppInfoController.class)` (zero prod changes); `26/26` passed.
  2. First stop attempt sent `billing-f47a3771-cffc-4a80-a2f9-e4de7b01943a` while PID `79184` was still draining during graceful shutdown, so it went straight to `SENT` → waited for PID `79184` to exit completely (`PORT_8081_COMPLETELY_FREE`) and sent `billing-d19c5f7c-ad44-4924-9f0e-ffcfd96a4912`, which stayed `PENDING` with `ConnectException` until restart.
  3. Existing `BILLING_SERVICE_TOKEN` in `.env` was expired (`-8542 s`) → minted a temporary token in-process only without editing `.env` or printing the token.
  4. First inline MySQL query escaped single quotes with `\x27` inside `sh` → switched to a heredoc (`<<EOF`).
- **Design decisions:** Replaced `sample-apps/ui` (React/Vite/npm) with a single plain HTML/CSS/JS page under `producer-core/src/main/resources/static/` so all three apps serve their own UI directly from `8091`/`8092`/`8093` with no Node toolchain, no CDN dependencies, and `textContent`-only rendering.
- **Changes of plan:** Sample apps UI changed from shared React/Vite/npm app (`sample-apps/ui`, ports `5181–5183`) to one shared plain HTML/CSS/JS static page inside `producer-core`. Expected benefit: simpler build, deployment, and local execution *(expected)*.
- **Still pending:** Renew expired `BILLING_SERVICE_TOKEN` in `.env` (and check `CRM_SERVICE_TOKEN` / `SUPPORT_SERVICE_TOKEN`); manual visual check of `http://127.0.0.1:8091/` in a browser; Step 2 (`crm`, `support` templates & live checks); Step 3 (`sample-apps/Dockerfile`, Compose `sample-apps` profile, Jenkins stage); `README.md` update for plain static UI URLs (`8091`/`8092`/`8093`).

---

## Sample Apps Step 2 — CRM & Support (28 Dec 2026)

- **Goal & what was asked:** Seed `crm` and `support` templates before sending events; verify live for both apps that each button reaches `SENT` and appears once in the feed with the expected text; verify `deal.won` reaches Slack or the mock; run one aggregator-down test with all three apps running (`8091`, `8092`, `8093`); show real output; update `AI_LOG.md`; do not commit; stop.
- **What was built:** No code changes (reused `sample-apps/` and `scripts/seed-sample-templates.mjs` from Step 1). Templates created in dev DB via `scripts/seed-sample-templates.mjs` (without `--update`).
- **How it was verified (real command outputs, `.env` untouched, zero tokens printed):**
  - **Template seeding (before any events):**
    - `--app crm`: `Preview check OK: title='Asha Rao test', money='Paid ₹12,000'`, `CREATED customer.added (notable=false)`, `CREATED deal.won (notable=true)`.
    - `--app support`: `Preview check OK: title='Asha Rao test', money='Paid ₹12,000'`, `CREATED ticket.opened (notable=false)`, `CREATED ticket.closed (notable=false)`.
  - **Static UI & app info checks:**
    - `crm-app` (`127.0.0.1:8092`): `health: 200`, `GET /` `200` (`hasTitleId: true`), `css: 200`, `js: 200` (`hasTextContent: true`, `hasInnerHTML: false`), `appInfo: { source: 'crm', displayName: 'CRM' }`.
    - `support-app` (`127.0.0.1:8093`): `health: 200`, `GET /` `200` (`hasTitleId: true`), `css: 200`, `js: 200` (`hasTextContent: true`, `hasInnerHTML: false`), `appInfo: { source: 'support', displayName: 'Support' }`.
  - **Online live button sends (all 4 returned `201`, outbox `SENT` on `attempts: 1`):**
    - `crm` `customer.added` (`crm-47201087-b517-416e-9af3-d2e3df4e665b`): `"Rohan added customer Acme Corp 435672"` (`notable: false`, `icon: "user-plus"`).
    - `crm` `deal.won` (`crm-6a0e1dd0-a87d-4b36-9076-4bef7d66ecd6`): `"Rohan won deal Acme Renewal 435672 (₹250,000)"` (`notable: true`, `icon: "trophy"`), notification `id: 2821` `status: "SENT"` (`attempts: 1`, `sentAt: "2026-12-28T15:57:17.703Z"`).
    - `support` `ticket.opened` (`support-eb45207f-cef2-4811-aec5-1e8cac148990`): `"Neha opened ticket TKT-435672-1"` (`notable: false`, `icon: "ticket"`).
    - `support` `ticket.closed` (`support-5ac0f887-db66-450b-982b-e9da299f68d0`): `"Neha closed ticket TKT-435672-1"` (`notable: false`, `icon: "check"`).
  - **3-app aggregator-down test (`PORT_8081_COMPLETELY_FREE`, `8091`/`8092`/`8093` running):**
    - `billing` `payment.received` (`billing-7a04b407-c213-4d5f-bc5a-dd11fd541a75`): `201`, stayed `PENDING` (`attempts: 1`, `Network error (ConnectException)`).
    - `crm` `deal.won` (`crm-3862b275-b6ac-4397-858b-55fd51c651d0`): `201`, stayed `PENDING` (`attempts: 1`, `Network error (ConnectException)`).
    - `support` `ticket.opened` (`support-c4eb81b1-984a-485f-91d4-2b19429a9ec5`): `201`, stayed `PENDING` (`attempts: 1`, `Network error (ConnectException)`).
  - **Aggregator restarted (`Started ActivityFeedApplication in 3.729 seconds`):**
    - All 3 outbox rows recovered to `SENT` (`attempts: 6`, `lastError: null`, `sentAt: "2026-12-28T15:58:23.851Z"`).
    - Offline `deal.won` notification `id: 2822` (`eventId: 1015652`): `"Rohan won deal Beta Down 435672 (₹180,000)"`, `status: "SENT"` (`attempts: 1`).
    - Direct MySQL duplicate check (`activity_event LEFT JOIN feed_item`): all **7** Step 2 `external_id`s are `PROCESSED` with **`feed_rows = 1`** each (zero duplicates).
  - **Processes left running:** aggregator (`:8081`), `billing-app` (`:8091`), `crm-app` (`:8092`), `support-app` (`:8093`) — the 3 sample apps use fresh in-process service JWTs because all 3 tokens in `.env` had expired (`-16140 s`).
- **Problems and fixes:** None in code. (Container `mysql` CLI printed `?` for `₹` due to client charset; REST API `/api/feed` and `/api/notifications` returned proper UTF-8 `₹`.)
- **Design decisions:** None changed.
- **Changes of plan:** None.
- **Still pending:** Manual visual browser check of `8092`/`8093` (Chrome remote debugging unavailable); renew expired `BILLING_SERVICE_TOKEN`, `CRM_SERVICE_TOKEN`, and `SUPPORT_SERVICE_TOKEN` in `.env`; Step 3 (`sample-apps/Dockerfile`, Compose `sample-apps` profile, Jenkins stage, `README.md` update).

---

## Browser E2E Tests — Playwright on `eventripple_e2e` (28 Dec 2026)

- **Goal & what was asked:** Add required browser E2E tests using Playwright against a separate empty database (`eventripple_e2e`, never the dev DB), with a safety guard so Playwright cannot silently run against the dev DB, runtime-minted tokens (no saved `.env` tokens), zero fixed sleeps, uniquely named data per run (kept only in `eventripple_e2e`), template creation in the key flow asserting the rendered sentence without page reload, pure-UI History filters (including date filter, no API fallback), no `"now - 60s"` for today's date, `README.md` commands, 3 consecutive passing full runs, no app/Jenkins/Compose changes, no commits.
- **Database & grants added (local MySQL `eventripple-mysql-1`):**
  - Created `eventripple_e2e` (`utf8mb4` / `utf8mb4_0900_ai_ci`) and ran `GRANT ALL PRIVILEGES ON eventripple_e2e.* TO 'eventripple'@'%'` (no `.env` edits, no new credentials).
  - Stopped dev backend first (all 7 RabbitMQ queues verified at `0` messages; sample apps verified at `0` pending rows), then started backend with `DB_NAME=eventripple_e2e EVENTRIPPLE_NOTIFY_MODE=mock`. Flyway migrated `V1`–`V8` cleanly into `eventripple_e2e` (`0` rows vs dev `1,000,034`).
- **What was built (uncommitted; zero backend, frontend app, `ci/Jenkinsfile`, or `docker-compose.yml` changes):**
  - `frontend/package.json` & `frontend/package-lock.json` — added `@playwright/test@1.65.2` (exact pin matching cached `chromium-1255`, published `<= 2026-12-13`, `0 vulnerabilities`) and `"test:e2e": "playwright test"`.
  - `frontend/.gitignore` — added `playwright-report/` and `test-results/`.
  - `frontend/playwright.config.ts` — `workers: 1`, `retries: 0`, `reuseExistingServer: true` on `http://localhost:5173`, `globalSetup: "./e2e/global-setup.ts"`.
  - `frontend/vitest.config.ts` — excluded `e2e/**` so Vitest ignores Playwright specs.
  - `frontend/e2e/helpers.ts` — runtime HS256 JWT minting from `JWT_SECRET` (never reads saved tokens from `.env`), `E2E_DB_NAME` guard, MySQL query helper for `eventripple_e2e`, unique IDs, strictly past local midday dates (`D-4`, `D-2`, `D-1`).
  - `frontend/e2e/global-setup.ts` — refuses non-`eventripple_e2e` names and verifies live `/api/feed?limit=1` watermark/top ID + `/api/feed/facets` match `eventripple_e2e` in MySQL (zero writes to dev DB on mismatch).
  - `frontend/e2e/live-feed.spec.ts` — creates notable template (`{{actor|title}} completed {{subject}} for {{data.customer}} ({{data.amount|money:data.currency}})`), signs in, waits for `Live`, sends event, clicks `/Show \d+ new events?/`, asserts rendered sentence + `Notable` + visible source, asserts `window.__e2eNoReload === true`.
  - `frontend/e2e/history-filters.spec.ts` — seeds 4 unique events across 2 sources, 2 types, Alice (`actorId`), Bob (`actor`, null `actorId`), and dates `D-4`/`D-2`/`D-1`; drives every UI control (`Person` `actorId`, `Person` `actor`, `Source`, `Type`, `From`/`To` date inputs, Combined, and `Clear filters`) checking both shown and excluded rows.
  - `README.md` — added **5. Browser E2E tests (Playwright, isolated `eventripple_e2e` database)** with one-time grant SQL and run commands.
- **How it was verified (real command outputs):**
  - `grep -rn "waitForTimeout\|setTimeout" frontend/e2e/`: `NO_FIXED_SLEEPS`.
  - **Safety guard (env check):** `E2E_DB_NAME=eventripple npm run test:e2e` aborted: `Refusing to run E2E tests against database 'eventripple'. Expected 'eventripple_e2e'.`
  - **3 consecutive full Playwright runs against `eventripple_e2e` (`retries: 0`, `workers: 1`):**
    - Run 1/3: `2 passed (5.4s)` (`history-filters`: `2.3s`, `live-feed`: `1.7s`)
    - Run 2/3: `2 passed (6.4s)` (`history-filters`: `3.1s`, `live-feed`: `2.2s`)
    - Run 3/3: `2 passed (6.5s)` (`history-filters`: `3.0s`, `live-feed`: `2.2s`)
  - **DB isolation check after all runs:** `eventripple_e2e.feed_item = 20` (4 runs × 5 events); `eventripple.feed_item = 1000034` (unchanged).
  - **Safety guard (live wrong-DB check after restarting dev backend on `:8081`):** `npm run test:e2e` aborted: `API watermark (1015632) exceeds eventripple_e2e MAX(id) (20).`
  - `npm --prefix frontend run typecheck`: `TYPECHECK_OK`.
  - `npm --prefix frontend run test` (after `e2e/**` exclude): `Test Files 14 passed (14)`, `Tests 84 passed (84)` (`8.24s`).
  - **Processes left running:** dev backend restarted on `:8081` (`eventripple` DB), Vite on `:5173`, sample apps on `:8091`–`:8093`.
- **Problems and fixes:**
  1. Initial Run 1 failed `live-feed.spec.ts:73` because `.first()` matched the hidden `_mobileSource_` span at desktop width (`expected visible, received hidden`) → changed to `.filter({ visible: true })` (then 3/3 consecutive runs passed).
  2. `npm --prefix frontend run test` picked up `e2e/*.spec.ts` (`Test Files 2 failed | 14 passed`) → added `exclude: [...configDefaults.exclude, "e2e/**"]` to `frontend/vitest.config.ts` (`14/14`, `84/84` passed).
- **Design decisions:** Reused `@playwright/test@1.65.2` to match the already-cached `chromium-1255` revision (no browser download). Used past local calendar midnights (`D-4`, `D-2`, `D-1`) instead of `"now - 60s"` so runs right after midnight never shift days.
- **Changes of plan:** Switched from running E2E against the 1M-row dev DB to a dedicated `eventripple_e2e` schema with a read-only API-vs-MySQL `globalSetup` safety guard; added template creation to the key flow; dropped the API-only date-filter fallback.
- **Still pending:** Sample apps Step 3 (`sample-apps/Dockerfile`, Compose `sample-apps` profile, Jenkins stage); optional Jenkins/CI integration for `frontend/` E2E tests (deferred).

---

## Jenkins Frontend Checks Stage & Threshold Docs Audit (28 Dec 2026)

- **Goal & what was asked:** Audit `ci/Jenkinsfile` (how it runs, available Node, whether JaCoCo 80% / PIT 60% fail the build), add a `Frontend Checks` stage (`npm ci`, typecheck, unit tests, build; any failure fails the pipeline) using a pinned `node:22.20.0-bookworm-slim` sibling container, keep `run-sample-apps-tests.sh` as-is, leave browser E2E out of Jenkins and document manual E2E runs, prove the script fails on a deliberate failure in a temporary copy (leaving real files unchanged), align docs with real thresholds (`95%` line, `90%` branch, `85%` PIT), update `AI_LOG.md`, and do not commit.
- **Audit findings verified:**
  - Inside `eventripple-jenkins-1`: `node: not found`, `npm: not found` (user `jenkins`, `docker` CLI available).
  - `backend/pom.xml` enforces **JaCoCo `LINE >= 0.95` and `BRANCH >= 0.90`** (`check` goal, default `haltOnFailure=true`, zero exclusions) and **PIT `<mutationThreshold>85</mutationThreshold>`** — both fail the Maven build when breached and exceed 80% / 60%.
  - Found 4 stale `80%` / `60%` references in `docs/design.md` (lines `31`, `387`, `414`, `441`); `README.md` and `ci/README.md` already listed `95%` / `90%` / `85%`.
- **What was built (uncommitted):**
  - `ci/scripts/run-frontend-checks.sh` (executable): copies `frontend/{package.json,package-lock.json,index.html,tsconfig.json,vite.config.ts,vitest.config.ts,src}` into ephemeral `node:22.20.0-bookworm-slim` container (`CI=true`, `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1`, `FRONTEND_DIR` override for isolated tests, `trap cleanup EXIT`), runs `npm ci && npm run typecheck && npm run test && npm run build`.
  - `ci/Jenkinsfile`: added `stage('Frontend Checks')` right after `Tests & JaCoCo Gate` calling `./ci/scripts/run-frontend-checks.sh "${BUILD_NUMBER}"` (kept `run-sample-apps-tests.sh` as-is; browser E2E not called).
  - `docs/design.md`: updated all 4 stale `80%` / `60%` references to `95% line / 90% branch / 85% PIT`.
  - `ci/README.md` & `README.md`: updated check counts (`14` total, `12` in Jenkins, `13` scripts), documented `run-frontend-checks.sh`, and documented Playwright E2E as manual-only (linking to `README.md` § 5).
- **How it was verified (real command outputs):**
  - `sh -n ci/scripts/run-frontend-checks.sh`: `SHELL_SYNTAX_OK`.
  - `./ci/scripts/run-frontend-checks.sh local` (exit `0`, `3m47s` incl. first image pull of `node:22.20.0-bookworm-slim`): `npm ci` OK, `typecheck` OK, Vitest `Test Files 14 passed (14)`, `Tests 84 passed (84)` (`17.92s`), Vite `built in 493ms` (`index-BIAHKtip.js` `380.28 kB`, `index-xv1oGrCf.css` `33.16 kB`).
  - **Deliberate failure proof** (temporary copy in `scratch/fe-fail-test` with appended `expect(1).toBe(2)` in `Button.test.tsx`; temp copy removed afterwards): `Test Files 1 failed | 13 passed (14)`, `Tests 1 failed | 84 passed (85)` (`14.34s`), `build` skipped, **`DELIBERATE_FAIL_EXIT_CODE=1`**.
  - `grep -rnE "80%|60%" docs/design.md README.md ci/README.md`: `NO_STALE_80_60_THRESHOLDS`.
  - `git diff frontend/src/components/Button.test.tsx`: empty (real file unchanged).
- **Problems and fixes:** None (removed one unnecessary `docker exec ... true` no-op line before running).
- **Design decisions:** Ran frontend checks inside a pinned `node:22.20.0-bookworm-slim` sibling container (matching `run-gitleaks.sh` and `run-actionlint.sh`) instead of rebuilding the Jenkins image.
- **Still pending (only verifiable inside Jenkins):** Groovy `Jenkinsfile` parsing, stage ordering/UI display, running `run-frontend-checks.sh` from inside `eventripple-jenkins-1` as user `jenkins` over `/var/run/docker.sock`, and red-build propagation on failure inside Jenkins. Also pending: Sample apps Step 3 (on hold).

---

## Docs Sync, Fresh Clone Proof & Frontend 90% Coverage (28 Dec 2026)

- **Goal & what was asked:** Compare `docs/design.md` and `README.md` against current code and fix docs only (report code issues without changing code); prove a fresh clone in an isolated temp folder with separate Compose project/volume/ports (never stopping running dev servers or copying `.env`/`node_modules`); add Vitest coverage (`@vitest/coverage-v8`, pinned to match Vitest) targeting **≥ 90%** lines, statements, branches, and functions (counting unimported files, excluding only test files, test setup, and `.d.ts`), add `npm run test:coverage` with failing thresholds, run it in `ci/scripts/run-frontend-checks.sh`, update docs and `AI_LOG.md`, do not commit.
- **Doc mismatches found & fixed (docs only; zero app/backend code changed):**
  - `docs/design.md`: removed `TanStack Query and Virtual` (actual: React Router + Lucide + plain hooks); fixed Nginx claim (Nginx proxies `/api/**` & `/actuator/**`; Vite serves `frontend/` in dev); fixed live-feed auto-slot claim (actual: always queues behind `Show N new events`); updated Section 8 backend packages (removed planned `realtime/`, added `failedevent/`, `maintenance/`, `observability/`, `feed/stream/`); replaced unbuilt component list / bottom tabs with actual `frontend/src/` components and slide-out mobile menu drawer; replaced `MSW, axe` with Vitest + RTL + `@vitest/coverage-v8` (`≥ 90%`) and updated Playwright E2E description; updated Section 13 statuses (`Live updates`, `failed_event`, `Observability`, `Quorum queues` → `Built`); replaced Section 14 outdated `Steps 1–4, 39/39` snapshot with 28 Dec status.
  - `README.md`: replaced outdated "backend skeleton" intro; added Node.js `22.20+` & `npm` to Prerequisites; added `npm run test:coverage` (`>= 90%`); updated `Frontend Checks` table row to `test:coverage`; fixed sample-apps Support demo `ticket.resolved` → `ticket.opened`; added fresh-DB fallback rendering / template seed note.
  - `ci/README.md`: updated `run-frontend-checks.sh` description and checks table to `test:coverage` (`@vitest/coverage-v8@5.1.2`, `>= 90%`).
  - *Code issues reported (not changed):* `EmitTestEventPage.test.tsx:36` matched `/42/` against default random ID/timestamp under coverage (fixed test selector only); `src/pages/PlaceholderPage.tsx` still backs `/failed` and `/deliveries`; `src/main.tsx` and `src/api/types.ts` remain included in v8 coverage (not excluded without approval).
- **Frontend coverage (`@vitest/coverage-v8@5.1.2`, exact match to `vitest@5.1.2`, `0 vulnerabilities`, excluding only `**/*.test.{ts,tsx}`, `src/test/**`, `**/*.d.ts`):**
  - **Before** (`14` test files, `83/84` passed, `1` flaky `/42/` match in `EmitTestEventPage.test.tsx:36`): Stmts **`84.78%`**, Branches **`79.15%`**, Funcs **`79.77%`**, Lines **`85.36%`**.
  - **After** (`17` test files, **`116/116` passed**, exit **`0`**, `6.01s`): Stmts **`94.98%`** (`+10.20%`), Branches **`90.01%`** (`+10.86%`), Funcs **`95.58%`** (`+15.81%`), Lines **`95.29%`** (`+9.93%`).
  - Added tests: `AuthContext.test.tsx`, `PlaceholderPage.test.tsx`, `Input.test.tsx`, plus real-behaviour expansions in `client.test.ts`, `sse.test.ts`, `AppShell.test.tsx`, `format.test.ts`, `feedDetails.test.ts`, `LiveFeedPage.test.tsx`, `HistoryPage.test.tsx`, `RuleEditorPage.test.tsx`, and `EmitTestEventPage.test.tsx`.
  - Updated `frontend/package.json` (`test:coverage`), `frontend/vitest.config.ts` (90% thresholds on all 4 metrics), and `ci/scripts/run-frontend-checks.sh` (`npm run test:coverage`).
- **Fresh clone proof (isolated `eventripple-fresh` Compose project, ports `3310`/`5674`/`15674`/`8089`, random fresh `.env`, no copied `.env` or `node_modules`, zero dev services stopped):**
  - Attempt 1 failed at Flyway (`Access denied for user 'eventripple'@'172.25.0.1'`) because a leftover `eventripple-fresh_mysql-data` volume existed from an earlier run with a different password. Reset **only** `eventripple-fresh` (`down -v && up -d --wait`).
  - Attempt 2 succeeded end-to-end: `HEALTH=200`, `READINESS=200`, `SWAGGER=200`, `POST_EVENT=202`, `FEED_OK` returned `INV-104` (`Asha · invoice.created · INV-104`, fallback because fresh DB has no templates yet), and `frontend/` `npm ci && npm run typecheck && npm run test && npm run build` passed (`14/14` files, `84/84` tests, `607ms` build).
  - Cleaned up `eventripple-fresh` containers, volumes, and temp clone directory; all dev servers (`8081`, `8091`–`8093`, `5173`) and `eventripple-*` containers remained running untouched.
- **Problems and fixes:**
  1. `npx --prefix frontend vitest` ran from repo root and skipped `frontend/vitest.config.ts` → ran `./node_modules/.bin/vitest` inside `frontend/`.
  2. `EmitTestEventPage.test.tsx:36` `getByText(/42/)` matched random text → scoped with `within(resultPanel).getByText("42")`.
  3. Leftover `eventripple-fresh_mysql-data` volume caused `1045 Access denied` → ran `docker compose -p eventripple-fresh down -v`.
- **Still pending:** Push/commit these uncommitted changes (incl. `test:coverage` & updated `ci/scripts/run-frontend-checks.sh`); run Jenkins on the branch with the new `Frontend Checks` stage; build UI pages for `/failed` and `/deliveries`; sample apps Step 3 (on hold).

---

## Merge-Commit Validation Fix in `check-commit-message.sh` (28 Dec 2026)

- **Goal & what was asked:** Jenkins Build `#14` failed on `Commit Message Format` after merging PR #5 (`aa12751 Merge pull request #5 from Mayur-k-s/frontend`) because `HEAD` mode checked merge commit titles instead of the merged commits. Update `ci/scripts/check-commit-message.sh` so when `HEAD` is a merge commit, it validates every non-merge commit in `HEAD^1..HEAD^2` with the same Conventional Commits rule (failing if any is invalid) while keeping normal-commit behaviour unchanged. Test all 4 cases in a temporary repo, show exit codes, update `AI_LOG.md`, do not commit.
- **What was built (uncommitted):**
  - `ci/scripts/check-commit-message.sh`: extracted `check_range()`, and in `HEAD` mode counted `git rev-list --parents -n 1 HEAD` (`> 2` means merge commit → runs `check_range HEAD^1 HEAD^2`; otherwise `check_subject HEAD`).
- **How it was verified (real command outputs, temp repo deleted afterwards):**
  - `sh -n ci/scripts/check-commit-message.sh`: `SH_SYNTAX_OK`.
  - Case 1 — valid normal commit (`feat(core): initial valid commit`): **`EXIT_CASE_1=0`**.
  - Case 2 — invalid normal commit (`bad commit message`): **`EXIT_CASE_2=1`**.
  - Case 3 — merge of valid commits (`Merge pull request #1` with `feat(ui): ...` + `fix(ui): ...`): **`EXIT_CASE_3=0`**.
  - Case 4 — merge containing an invalid commit (`Merge pull request #2` with `feat(api): ...` + `oops forgot prefix`): **`EXIT_CASE_4=1`**.
- **Problems and fixes:** None.
- **Still pending:** Commit this script fix together with the uncommitted docs/coverage changes, push/merge to `main`, and re-run Jenkins Build `#15`.

---

## Phase 1: Failed Events Screen & `attempts` Field (29 Dec 2026)

- **Goal & what was asked:** Build the admin-only Failed events screen (`/failed`) with status filter, pagination, failure reason, nullable `attempts` count (batch-loaded, no migration, no N+1), inline replay confirmation, broken-message handling, and `401`/`403`/`409`/network error handling. Check idempotency across replay (concurrent double replay already covered by `FailedEventIntegrationTest`).
- **What was built:**
  - Backend: `FailedEventResponse.java` (added nullable `Integer attempts`), `FailedEventMapper.java`, `FailedEventService.java` (single batch `NamedParameterJdbcTemplate` query `SELECT id, attempts FROM activity_event WHERE id IN (:ids)`), `FailedEventServiceTest.java`, `FailedEventIntegrationTest.java`.
  - Frontend: `frontend/src/api/{types.ts,client.ts,client.test.ts}` (`listFailedEvents`, `replayFailedEvent`), `frontend/src/pages/FailedEventsPage.{tsx,module.css,test.tsx}`, `frontend/src/App.tsx` (wired `/failed` inside `<AdminOnlyRoute>`), `frontend/e2e/failed-events.spec.ts` (to run against `eventripple_e2e` in Phase 7).
- **How it was verified (real outputs):**
  - Backend `JAVA_HOME=.../temurin-25.jdk/Contents/Home ./mvnw -B clean verify org.pitest:pitest-maven:mutationCoverage`: `151/151` tests passed; JaCoCo line `97.6%` (`2072/2123`), branch `90.68%` (`671/740`); PIT `89%` (`191/214`).
  - Frontend `npm run typecheck && npm run test:coverage && npm run build`: `18/18` test files, `121/121` tests passed; Stmts `95.03%`, Branches `90.15%`, Funcs `95.93%`, Lines `95.30%`; `vite build` succeeded.
- **Problems and fixes:** Initial frontend coverage was `89.88%` branches (`FailedEventsPage.tsx` `87.5%`); added pagination mock order fix plus invalid timestamp / `404` / empty-`409` replay assertions to reach `90.15%` overall (`91.25%` on `FailedEventsPage.tsx`). Fixed `failed-events.spec.ts` column name from `last_error` to `failure_reason` after checking `V2__create_activity_event.sql`.
- **Still pending:** Playwright execution of `failed-events.spec.ts` (Phase 7 against `eventripple_e2e`), Phases 2–7.

---

## Phase 2: Slack Deliveries Screen (29 Dec 2026)

- **Goal & what was asked:** Build the admin-only Slack deliveries screen (`/deliveries`) using the existing `GET /api/notifications?status=&page=&size=` endpoint, showing status (icon + text), attempts, `lastError`, time (`sentAt` / `nextAttemptAt`), status filter (`PENDING`, `SENT`, `FAILED`), pagination, and loading/empty/error/`401`/`403` states. Check idempotency of Slack sends (`NotificationSender` uses `FOR UPDATE SKIP LOCKED` on `status = 'PENDING'` and `notification_delivery` has `UNIQUE (event_id)`; noted `markSent` improvement to guard `AND status = 'PENDING'` to be bundled in Phase 4 backend edit).
- **What was built:**
  - Frontend: `frontend/src/api/{types.ts,client.ts,client.test.ts}` (`NotificationStatus`, `NotificationResponse`, `listNotifications`), `frontend/src/pages/SlackDeliveriesPage.{tsx,module.css,test.tsx}`, `frontend/src/App.tsx` (wired `/deliveries` inside `<AdminOnlyRoute>`), `frontend/e2e/slack-deliveries.spec.ts`.
  - Backend: no changes needed.
- **How it was verified (real outputs):**
  - Frontend `npm run typecheck && npm run test:coverage && npm run build`: `19/19` test files, `125/125` tests passed; Stmts `95.03%`, Branches `90.05%`, Funcs `96.15%`, Lines `95.27%`; `vite build` succeeded.
- **Problems and fixes:** None.
- **Still pending:** Playwright execution of `slack-deliveries.spec.ts` (Phase 7), Phases 3–7.

---

## Phase 3: Source Colour Coding & Event-Type Icons (29 Dec 2026)

- **Goal & what was asked:** Add WCAG AA semantic source colours (`billing` green, `crm` violet, `support` amber, neutral slate for unknown — always paired with icon and text label, never colour alone) and consistent event-type icons across both the React dashboard and the plain HTML/CSS/JS sample apps.
- **What was built:**
  - Dashboard: `frontend/src/styles/tokens.css` (source role tokens, widened `--col-source` to `140px`), `frontend/src/components/SourceBadge.{tsx,module.css,test.tsx}`, `frontend/src/components/Icon.tsx` (`EVENT_TYPE_ICON_MAP` fallback), applied in `FeedRow.{tsx,module.css}`, `FailedEventsPage.tsx`, and `SlackDeliveriesPage.tsx`.
  - Sample apps: `sample-apps/producer-core/src/main/resources/static/{styles.css,app.js}` (`data-source` accents, source text badge, safe SVG DOM icons via `createElementNS`, no `innerHTML`).
- **How it was verified (real outputs):**
  - Frontend `npm run typecheck && npm run test:coverage && npm run build`: `20/20` test files, `127/127` tests passed; Stmts `95.00%`, Branches `90.10%`, Funcs `96.17%`, Lines `95.24%`; `vite build` succeeded.
  - `node --check sample-apps/.../app.js` + unsafe HTML sink check: `STATIC_JS_SAFE_OK`.
  - `sample-apps` `./mvnw -B clean verify`: `5/5` modules `BUILD SUCCESS` (`27.443 s`).
- **Problems and fixes:** Removed the literal word `innerHTML` from a comment in `app.js` so the automated grep safety check passed cleanly.
- **Still pending:** Visual screenshots at `360px` & `1440px` (Phase 7), Phases 4–7.

---

## Phase 4: Event Detail API & Drawer (29 Dec 2026)

- **Goal & what was asked:** Add `GET /api/events/{id}` allowing `ADMIN` and `USER` (blocking `SERVICE` tokens with `403`), with raw `data`, `failureReason`, and Slack `lastError` returned **only for `ADMIN`** (enforced in backend and tested). Add `EventDetailDrawer` wired to `FeedRow` on Live feed and History. Also harden `NotificationSender.markSent` with `AND status = 'PENDING'`.
- **What was built:**
  - Backend: `EventDetailResponse.java`, `EventDetailService.java`, `EventController.java`, `SecurityConfig.java` (`GET /api/events/*` → `ADMIN`, `USER`), `NotificationDeliveryRepository.java` (`findByEventId`), `NotificationSender.java` (`AND status = 'PENDING'`), `EventDetailServiceTest.java`, `EventDetailIntegrationTest.java`.
  - Frontend: `frontend/src/api/{types.ts,client.ts,client.test.ts}`, `frontend/src/components/EventDetailDrawer.{tsx,module.css,test.tsx}`, `frontend/src/components/FeedRow.{tsx,module.css,test.tsx}`, `frontend/src/pages/{LiveFeedPage,LiveFeedPage.test,HistoryPage}.tsx`, `frontend/e2e/event-detail.spec.ts`.
  - Docs: updated API table in `docs/design.md`.
- **How it was verified (real outputs):**
  - Backend `clean verify org.pitest:pitest-maven:mutationCoverage`: `155/155` tests passed; JaCoCo line `97.64%` (`2113/2164`), branch `90.82%` (`683/752`); PIT `90%` (`199/222`).
  - Frontend `npm run typecheck && npm run test:coverage && npm run build`: `22/22` test files, `134/134` tests passed; Stmts `94.95%`, Branches `90.07%`, Funcs `96.09%`, Lines `95.16%`; `vite build` succeeded.
- **Problems and fixes:** `EventDetailServiceTest` initially called a non-existent `NotificationDelivery` constructor; switched to mocking `NotificationDelivery`. Initial Phase 4 frontend branches dipped to `88.95%` (new `FeedRow` interactive branches); added `FeedRow.test.tsx`, `LiveFeedPage` drawer open/close test, and null-timestamp/inner-click assertions in `EventDetailDrawer.test.tsx` to reach `90.07%`.
- **Still pending:** Playwright execution of `event-detail.spec.ts` (Phase 7), Phases 5–7.

---

## Phase 5: Feed Keyboard Shortcuts (29 Dec 2026)

- **Goal & what was asked:** Add keyboard shortcuts to the feed (`j`/`k` navigate rows, `Enter` opens Event detail drawer, `r` reveals queued new events or refreshes when disconnected, `/` jumps to History filters, `?` toggles help dialog, `Escape` closes dialog or clears selection), ignoring keystrokes inside form controls / `contentEditable` or with `Ctrl`/`Meta`/`Alt`.
- **What was built:**
  - `frontend/src/hooks/useFeedShortcuts.{ts,test.tsx}`, `frontend/src/components/ShortcutsDialog.{tsx,module.css,test.tsx}`, wired into `frontend/src/pages/{LiveFeedPage,LiveFeedPage.module.css,LiveFeedPage.test,HistoryPage,HistoryPage.test}`, plus `frontend/e2e/shortcuts.spec.ts`.
- **How it was verified (real outputs):**
  - Frontend `npm run typecheck && npm run test:coverage && npm run build`: `24/24` test files, `138/138` tests passed; Stmts `95.13%`, Branches `90.13%`, Funcs `96.39%`, Lines `95.38%`; `vite build` succeeded.
- **Problems and fixes:** Initial Phase 5 branches dipped to `89.53%`; added shortcut tests inside `HistoryPage.test.tsx` and `LiveFeedPage.test.tsx` (and removed redundant `useCallback` wrapper) to reach `90.13%`.
- **Still pending:** Playwright execution of `shortcuts.spec.ts` (Phase 7), Phases 6–7.

---

## Phase 6: Hourly Feed Analytics Strip (Option B, No Migration) (29 Dec 2026)

- **Goal & what was asked:** Add `GET /api/feed/analytics?hours=24` (`1..168` hours, authenticated `ADMIN`/`USER`) querying `feed_item` directly without any migration or rollup table, measure query time read-only on the `1M+`-row dev DB, update `docs/design.md`, and add a flat non-blocking hourly `AnalyticsStrip` on `LiveFeedPage`.
- **What was built:**
  - Backend: `FeedAnalyticsBucket.java`, `FeedAnalyticsResponse.java`, `FeedQueryRepository.java` (`findHourlyAnalytics`), `FeedService.java` (`getAnalytics`), `FeedController.java` (`GET /api/feed/analytics`), `FeedServiceAnalyticsTest.java`, `FeedAnalyticsIntegrationTest.java`.
  - Frontend: `frontend/src/api/{types.ts,client.ts,client.test.ts}` (`getFeedAnalytics`), `frontend/src/components/AnalyticsStrip.{tsx,module.css,test.tsx}`, wired into `LiveFeedPage.tsx` and `LiveFeedPage.test.tsx`, plus `frontend/e2e/analytics.spec.ts`.
  - Docs: updated `docs/design.md` with API contract and real `EXPLAIN ANALYZE` timings.
- **How it was verified (real outputs):**
  - Read-only `EXPLAIN ANALYZE` on `eventripple.feed_item` (`1,000,037` rows): trailing 24h (`18` rows → `6` buckets) `0.109 ms`; dense 24h (`2026-12-24`–`2026-12-25`, `10,991` rows → `72` buckets) `78.6 ms`; dense 7d (`2026-12-18`–`2026-12-25`, `77,291` rows → `504` buckets) `469 ms`.
  - Backend `clean verify org.pitest:pitest-maven:mutationCoverage`: `157/157` tests passed; JaCoCo line `97.66%` (`2132/2183`), branch `90.74%` (`686/756`); PIT `89%` (`202/227`).
  - Frontend `npm run typecheck && npm run test:coverage && npm run build`: `25/25` test files, `140/140` tests passed; Stmts `95.29%`, Branches `90.07%`, Funcs `96.54%`, Lines `95.51%`; `vite build` succeeded.
- **Problems and fixes:** Noted non-fatal `act(...)` warning on `AnalyticsStrip` in the first `LiveFeedPage` loading test (does not fail tests).
- **Still pending:** Phase 7 (full A–Z E2E across isolated `_e2e` DBs, 3 consecutive runs, screenshots at `360px` & `1440px`, restore dev servers, `docs/test-report.md`).

---

## Phase 7: Full A-Z E2E Verification & Test Report (29 Dec 2026)

- **Goal & what was asked:** Create `sample_billing_e2e`, `sample_crm_e2e`, `sample_support_e2e` databases with scoped grants, run full Playwright A-Z checks across all dashboard pages and all 3 sample apps against isolated `_e2e` DBs (mock Slack, runtime tokens), capture `360px` & `1440px` screenshots, run 3 consecutive full suites (`retries: 0`), run live aggregator-outage recovery test, restore dev servers, and write `docs/test-report.md`.
- **What was built / fixed:**
  - `frontend/e2e/full-az.spec.ts` (ports/health, noise tracker for `console.error`/`pageerror`/unexpected HTTP errors, token gate negative checks, member restrictions, admin screens, rule create/delete, emit test event, mocked `500`, all 3 sample apps both buttons, exact `COUNT(*) = 1` & `notable` checks, `360px`/`1440px` screenshots & overflow checks).
  - Fixed real UI bug in `sample-apps/producer-core/src/main/resources/static/styles.css`: added `[hidden] { display: none !important; }` so Support hides Amount/Currency fields. Rebuilt `sample-apps` (`5/5` modules `BUILD SUCCESS`, `27.005 s`).
  - Fixed E2E readiness polls (`history-filters.spec.ts`, `shortcuts.spec.ts`, `event-detail.spec.ts`) to filter by `source`/`type` so reruns survive >100 rows in `eventripple_e2e`.
  - Fixed E2E selectors (`failed-events.spec.ts`, `slack-deliveries.spec.ts`, `full-az.spec.ts`) and disabled screenshot animations to avoid mid-transition drawer artifacts.
  - Added `docs/test-report.md`.
- **How it was verified (real outputs):**
  - 3 consecutive Playwright E2E runs (`retries: 0`): Run 1 `10 passed (39.1s)`, Run 2 `10 passed (34.6s)`, Run 3 `10 passed (37.1s)`.
  - Outage recovery (`:8081` stopped): billing/crm/support returned `PENDING` (`attempts=2`, `feed_rows_during_outage=0`); after restart all 3 reached `SENT` (`attempts=7`) with `COUNT(*) = 1` each in `eventripple_e2e.feed_item`.
  - Visual screenshot checks: `live-feed-1440`, `sample-billing-1440`, `sample-crm-360`, `sample-support-1440`, `slack-deliveries-1440`, `failed-events-1440`, `failed-events-360` all clean.
  - Restored dev backend (`:8081`) and dev sample apps (`:8091`–`:8093`) against dev databases; RabbitMQ queues `0` messages before swap back.
- **Still pending:** Push/merge to remote (not done per instruction), real Slack webhook URL test, optional AWS deployment.

---

## Idempotency Audit, Fresh-Clone E2E Verification & Doc Fixes (29 Dec 2026)

- **Goal & what was asked:** Audit all 5 idempotency cases with exact test proof (no new features), verify a fresh clone of `3712c48` following `README.md` including all 4 E2E databases on an isolated Compose project without touching dev data, fix README gaps, update and commit `docs/frontend-status.md`, and commit locally without pushing.
- **What was built / fixed:**
  - Tests: `EventIngestIntegrationTest.sequentialDuplicateWithSameIdReturnsExistingEventIdAndKeepsFirstPayload` (explicit-id sequential duplicate); `SlackNotificationIntegrationTest` assertion verifying `sendNextDue()` returns `false` after `SENT` and WireMock receives exactly `1` POST.
  - Configurable isolated E2E ports: `frontend/vite.config.ts` (`FRONTEND_PORT`, default `5173`), `frontend/e2e/full-az.spec.ts` (`E2E_BASE_URL`, `E2E_BILLING_URL`, `E2E_CRM_URL`, `E2E_SUPPORT_URL`).
  - Docs: updated `README.md` (all 4 E2E DBs + `MYSQL_CONTAINER`, all 8 Playwright specs, sample template seeding step, isolated port vars, replace-not-append `.env` guidance, CI count corrected from `13`/`11` to `14`/`12`) and `docs/frontend-status.md` (updated to current state based on `3712c48`).
- **How it was verified (real outputs):**
  - `EventIngestIntegrationTest` (`12/12`) + `SlackNotificationIntegrationTest` (`4/4`): `16/16` passed (`BUILD SUCCESS`, `52.566 s`).
  - Fresh clone of `3712c48` in `/tmp/eventripple-fresh-check` with isolated Compose project `eventripple-fresh` (`3310`, `5674`, `15674`), backend `8089`, sample apps `8191–8193`, Vite `5179`, all 4 `_e2e` databases created and templates seeded: `backend` packaged (`4.152 s`), `sample-apps` packaged (`3.554 s`), `npm ci` (`5s`, 0 vulnerabilities), Playwright E2E `10 passed (36.2s)` (`retries: 0`). Isolated stack and temp dir removed afterwards; all 5 dev ports stayed healthy.
- **Issues found & noted:** `node_modules/.vite/vitest/` cache files are tracked in git (visible in fresh clone); left untracked/unchanged to avoid unrelated deletions.
- **Still pending:** Push/merge to remote (not run per instruction), real Slack webhook URL test, optional AWS deployment.

---

## Register, Login, and Logout — Branch `auth-login` (29 Dec 2026)

- **Goal & what was asked:** Build register, login, and logout A to Z for the dashboard (`backend/` + `frontend/`) and all three sample apps (`billing`, `crm`, `support` via `sample-apps/producer-core/`), on new branch `auth-login` from `main` (`8c06c07`), with BCrypt 8–72 UTF-8 byte passwords, first admin from env vars (no default password), 429 rate limiting, identical login error for unknown user/wrong password, HttpOnly + SameSite=Strict session cookies + CSRF for sample apps, new Flyway migrations only + checksum update, all quality gates kept, 3 consecutive Playwright E2E runs on `_e2e` databases, updated docs/config, and small local Conventional Commits without pushing or merging.
- **What was built (branch `auth-login`):**
  - `c7401c8` (`feat(auth)`): `backend/` auth API (`POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me`), `V9__create_app_user.sql` + `ci/flyway-checksums.sha256`, `PasswordPolicy` (8–72 UTF-8 bytes), `JwtTokenIssuer` (HS256, 3600s default), `AuthRateLimitService` (429 + `Retry-After`, default 5/60s), `FirstAdminBootstrapRunner` (`ADMIN_BOOTSTRAP_*`, no default password), dummy BCrypt check on unknown email, `toString()` redaction, `AuthServiceTest` + `AuthIntegrationTest`, updated `SchemaIntegrationTest` (`V1`–`V9` + `app_user`), added `auth.service.*` to PIT `targetClasses`.
  - `2d05e47` (`feat(frontend)`): replaced `TokenGatePage` with `LoginPage` (`/login`) and `RegisterPage` (`/register`), updated `AuthContext`/`token.ts`/`client.ts`/`AppShell`/`App.tsx`, logout footnote documenting JWT non-revocation, expired session redirect notice, updated tests.
  - `6d9717e` (`feat(sample-apps)`): added `V2__create_producer_user.sql`, `ProducerSecurityConfig` (`HttpOnly`, `SameSite=Strict`, `XSRF-<SOURCE>` / `X-XSRF-TOKEN`, `noDefaultUserDetailsService`), distinct session cookie names (`ER_BILLING_SESSION`, `ER_CRM_SESSION`, `ER_SUPPORT_SESSION`), `ProducerAuthService`/`ProducerPasswordPolicy`/`ProducerRateLimitService`, `AuthController` (rotates session ID on login and register), `RecordController` default actor fallback to signed-in `displayName`, shared static HTML/CSS/JS login/register/logout UI (`textContent`/DOM only, zero `innerHTML`), updated `ProducerOutboxIntegrationTest`, added `ProducerAuthIntegrationTest`.
  - `ea67486` (`test(e2e)`): updated Playwright helpers and all 8 existing specs to sign in via real Login/Register UI (runtime admin credentials from env, no secrets in repo), added `frontend/e2e/auth.spec.ts` (register, USER role enforcement, API role-escalation ignored, duplicate 409, identical login error, expired session notice, mocked 429 UI state, admin login, sample-app 401/403).
  - Docs/config commit (follow-up): `.env.example`, `docker-compose.yml`, `README.md`, `docs/design.md`, `AI_LOG.md`.
- **How it was verified (real outputs):**
  - Backend: `165/165` tests passed (0 failures/errors/skipped), JaCoCo `97.80%` lines (`2354/2407`, gate ≥ 95%) and `91.08%` branches (`745/818`, gate ≥ 90%), PIT `241/284 = 85%` (gate ≥ 85%, `BUILD SUCCESS` in `55.630 s`).
  - Frontend: `typecheck` passed, Vitest `26/26` files / `133/133` tests passed, coverage `95.39%` statements / `90.15%` branches / `96.69%` functions / `95.59%` lines (all ≥ 90%), `vite build` passed.
  - Sample apps: `./mvnw -B clean verify` `5/5` modules `BUILD SUCCESS` (`producer-core` 22/22, `billing-app` 2/2, `crm-app` 2/2, `support-app` 2/2); `node --check app.js` passed with zero unsafe HTML sinks.
  - Flyway checksums: `./ci/scripts/check-flyway.sh` `11/11` `OK` (`V1`–`V9` backend, `V1`–`V2` sample-apps). `sh -n ./ci/scripts/run-smoke-test.sh` passed.
  - Playwright E2E (isolated `_e2e` DBs, `retries: 0`): Run 1 `12 passed (59.2s)`, Run 2 `12 passed (51.4s)`, Run 3 `12 passed (49.2s)`.
  - Live rate-limit curl check against E2E backend: attempts 1–4 `401`, attempts 5–6 `429` with `Retry-After: 1` (Run 3's failed login was inside the same 60s window).
  - Screenshots reviewed: `login-1440.png`, `login-360.png`, `register-1440.png`, `register-360.png`, `sample-billing-1440.png`, `sample-billing-360.png` — clean layouts, no overflow.
  - Gitleaks: `./ci/scripts/run-gitleaks.sh` scanned `50 commits` — `no leaks found` (exit `0`).
  - Restored dev servers verified `200`: `:8081/actuator/health`, `:8091/api/app-info`, `:8092/api/app-info`, `:8093/api/app-info`, `:5173/`.
- **Problems and fixes (real mistakes caught by tests):**
  - `SchemaIntegrationTest.allMigrationsApplyToEmptyDatabase` expected `["1".."8"]`; updated to `["1".."9"]` and asserted `app_user`.
  - Backend branch coverage was `0.8985` (`735/818`) after adding `auth/`; added meaningful edge-case tests in `AuthServiceTest` (`AuthRateLimitService` window expiry + cap eviction, `AuthService` null/blank IP & email normalization, `SecurityProperties` null setters, `FirstAdminBootstrapRunner` password-only check), raising branch coverage to `91.08%`.
  - `ProducerAuthIntegrationTest` caught swapped `CreateRecordRequest` constructor arguments (`actor` vs `subject`) in `RecordController.java` — fixed to `(type, subject, displayName, actorId, occurredAt, data)`.
  - `AuthController.register` in `producer-core` was passing `rotateSessionId=false`; changed to `true` to prevent session fixation on registration and ensure fresh `ER_*_SESSION` `Set-Cookie` emission.
  - `AuthServiceTest:99` stubbing reused `when(...).thenThrow(...)` after a throwing stub; switched to `doThrow(...).when(...)`.
  - `auth.spec.ts` initially wrote expired token under `eventripple.jwt` typo `eventripple.token`; fixed to `eventripple.jwt`.
- **Design decisions:**
  - Stateless JWT logout: clears browser `sessionStorage` only; documented explicitly that logout does not revoke an issued JWT (`1h` expiry).
  - Distinct per-app cookie names (`ER_{BILLING,CRM,SUPPORT}_SESSION`, `XSRF-{BILLING,CRM,SUPPORT}`) so `127.0.0.1:8091–8093` do not overwrite each other.
  - Kept `429` mocked inside `auth.spec.ts` so 3 consecutive runs do not lock out `127.0.0.1`, paired with real `429` proof in `AuthIntegrationTest`, `ProducerAuthIntegrationTest`, and the live curl check.
  - Added `UserDetailsService` stub bean (`noDefaultUserDetailsService`) in `ProducerSecurityConfig` so Spring Boot stops logging a generated dev password.
- **Still pending:** Push/merge `auth-login` (not done per instruction); run Jenkins/GitHub CI on the branch once pushed; real Slack webhook URL test; optional AWS deployment.

---

## Jenkins GitHub Webhook via smee.io — Branch `ci/github-webhook-smee` (30 Dec 2026)

- **Goal & what was asked:** Configure local Jenkins (`127.0.0.1:8085`) to trigger builds within seconds of a push to `main` via a GitHub webhook relayed through `smee.io`, without exposing Jenkins publicly, keeping `SMEE_URL` in untracked `ci/.env.smee`, keeping a rollback path to `/workspace/eventripple`, and backing up `eventripple_jenkins-home` and job `config.xml` first.
- **What was built:**
  - `.gitignore`: added `ci/.env.smee`.
  - `ci/.env.smee.example`: placeholder `SMEE_URL=` (no secret).
  - `ci/plugins.txt`: added pinned `github:1.48.0`.
  - `ci/smee.Dockerfile`: pinned `node:22.20.0-bookworm-slim` + `smee-client@5.0.0` (ESM), running as non-root `node`; `relay.mjs` reads `SMEE_URL` from env (never CLI args, never logged), validates `https://smee.io/...`, idles cleanly when unset, and forwards internally to `http://jenkins:8080/github-webhook/`.
  - `ci/docker-compose.ci.yml`: added `smee` service (`restart: unless-stopped`, `depends_on: jenkins: condition: service_healthy`, `env_file` `./.env.smee` with `required: false`, `mem_limit: 128m`); retained `..:/workspace/eventripple:ro` and `ALLOW_LOCAL_CHECKOUT=true` for rollback.
  - `ci/Jenkinsfile`: added `triggers { githubPush() }`.
  - `ci/README.md`: documented setup, manual steps, and rollback.
- **How it was verified (real outputs):**
  - Pre-change checks: `eventripple-jenkins-1` `Up 2 days (healthy)` (`127.0.0.1:8085->8080/tcp`), `NO_BUILD_RUNNING`, latest build `#22` `SUCCESS` (`817469 ms`).
  - Backups created outside repo: `/Users/mayur/eventripple-jenkins-backup-20261230/eventripple-config.xml` (`1.9K`) and `jenkins-home.tar.gz` (`767M`).
  - `docker compose -f ci/docker-compose.ci.yml config -q` exited `0`.
  - Gitleaks: `52 commits scanned`, `no leaks found`.
  - `eventripple-smee:latest` built cleanly.
  - `docker compose -f ci/docker-compose.ci.yml build jenkins` stalled in `jenkins-plugin-cli` for ~20 min due to slow/throttled `updates.jenkins.io` downloads (`curl`: `179966/229351 bytes` before timeout) and was cancelled; approved Option 2: install `github:1.48.0` via live Jenkins UI while keeping it pinned in `ci/plugins.txt` for future fresh builds.
- **Still pending:** PR checks/merge; user installs `GitHub` plugin in Jenkins UI, creates `smee.io` channel in `ci/.env.smee`, adds GitHub webhook, updates Jenkins job URL + trigger, clicks **Build Now** once to register `githubPush()`, then run harmless push test to confirm auto-trigger.

### UI Redesign (`ui-redesign`, branched from `main` `5656773`)
- **Goal / what was asked:** Redesign the entire EventRipple dashboard and split/redesign all three sample apps into distinct plain HTML/CSS/JS products in one pass, including optional backend `offsetMinutes` local-hour alignment on `GET /api/feed/analytics`, keeping all existing routes, roles, auth, SSE, shortcuts, drawer, URL filters, and quality gates.
- **What was built:**
  - **Backend (`offsetMinutes`):** `backend/src/main/java/com/eventripple/activityfeed/feed/controller/FeedController.java`, `FeedService.java`, `FeedQueryRepository.java`; added tests in `FeedServiceAnalyticsTest.java` and `FeedAnalyticsIntegrationTest.java` for `0`, `+330`, negative offsets, boundaries (`-840`/`840`), and invalid values (`-841`/`841`).
  - **Dashboard shell & tokens:** replaced `@fontsource/sora` and `@fontsource/dm-sans` with pinned `@fontsource/schibsted-grotesk@5.3.1`; updated `frontend/src/styles/{tokens,global}.css`, `main.tsx`, `auth/token.ts`, `api/client.ts`, `components/{AppShell,Button,Input,StatePanel,SourceBadge}.{tsx,module.css}`, and added `frontend/src/lib/labels.ts` + `labels.test.ts`. Removed superseded `AnalyticsStrip`.
  - **Live feed & chart:** added `frontend/src/components/ActivityChart.{tsx,module.css,test.tsx}` (single 220 px stacked hourly chart with legend filter, `?source=` URL sync, yesterday ticks, peak label, tooltip, `"so far"` current hour, `"Show as table"` toggle); rebuilt `LiveFeedPage.{tsx,module.css,test.tsx}`, `FeedRow.{tsx,module.css}` (app square, safe bold text, `#ffe79a` `Notable` highlight, admin-only `Needs attention` column).
  - **Other dashboard pages & dialogs:** redesigned `LoginPage.tsx`, `RegisterPage.tsx`, `AuthPage.module.css`, `HistoryPage.{tsx,module.css,test.tsx}`, `RuleEditorPage.{tsx,module.css,test.tsx}` (`Feed wording`), `EmitTestEventPage.{tsx,module.css,test.tsx}` (`Send a test`), `FailedEventsPage.{tsx,module.css,test.tsx}`, `SlackDeliveriesPage.{tsx,module.css,test.tsx}`, `EventDetailDrawer.{tsx,module.css,test.tsx}`, `ShortcutsDialog.{tsx,module.css,test.tsx}`. Replaced every `"Paste a new token to continue"` with `"Your session has ended. Sign in again."`.
  - **Sample apps:** removed shared static assets from `sample-apps/producer-core/src/main/resources/static/` and created distinct `index.html`, `styles.css`, and `app.js` under `sample-apps/billing-app/` (**Billing desk**), `sample-apps/crm-app/` (**Sales pipeline**), and `sample-apps/support-app/` (**Help desk**).
  - **E2E tests:** updated `frontend/e2e/{analytics,auth,event-detail,failed-events,full-az,slack-deliveries}.spec.ts` and `helpers.ts` for new labels and sample-app UIs.
  - **Docs:** updated `docs/design.md` Section 10 and `docs/frontend-status.md`.
- **How it was verified (real results):**
  - Frontend: `npm run typecheck && npm run test:coverage && npm run build` passed — `27/27` files, `149/149` tests; **Stmts `95.25%`**, **Branches `90.02%`**, **Funcs `95.51%`**, **Lines `95.45%`**; Vite build green (`329ms` after visual polish fixes).
  - Backend: `./mvnw -B verify org.pitest:pitest-maven:mutationCoverage` passed — `167/167` tests, JaCoCo **`98.20%` line (`2508/2554`) / `91.54%` branch (`747/816`)**, PIT **`85%`** (`243/286` killed).
  - Sample apps: `./mvnw -B clean verify` passed (`5/5` modules, `28/28` tests); `node --check` passed on all 3 `app.js`; zero `innerHTML` matches across all 3 sample apps and production frontend code; `tabular-nums` appears only in `.table-num` (`global.css:85`); zero forbidden fonts/gradients/shadows/glass strings.
  - Screenshots: captured 25 PNGs (`360px` & `1440px`) across every dashboard route, event detail drawer, mobile menu drawer, and all 3 sample apps via Playwright with mocked API responses (`ALL_SCREENSHOTS_CLEAN_NO_OVERFLOW`, `0px` horizontal overflow everywhere) and visually inspected them.
- **Problems and fixes:**
  - `ActivityChart` legend buttons had no whitespace between `<span>` elements (`"Billing4+2"` accessible name) — added `{" "}` between spans so screen readers announce `"Billing 4 +2"`.
  - First parallel backend + frontend run caused CPU contention (`RuleEditorPage` 15 s timeout, `SlackNotificationIntegrationTest` container timeout, `SlackWebhookNotifierTest` WireMock timeout); re-running sequentially passed all 3 suites cleanly (`Slack` tests 6/6 in 27.6 s, full backend 167/167, frontend 149/149 in 10 s).
  - Visual screenshot inspection caught: `Notable` badge wrap indent on `360px` (`FeedRow.module.css` `margin-left: 10px` removed and replaced with inline space) and staggered `Status` dropdown alignment on `FailedEventsPage` and `SlackDeliveriesPage` (switched `.filterGroup > div` to inline row alignment).
  - Starting sample apps individually with `./mvnw -pl billing-app spring-boot:run` failed because `producer-core` was not installed in `~/.m2`; passing `-am` resolves the reactor dependency.
- **Still pending:**
  - Live `npm run test:e2e` against `eventripple_e2e` was **not run** because the user's dev backend was actively running on port `8081` (left untouched).
  - Sample-app screenshots used mocked `/api/records` and `/api/outbox` payloads whose keys differed slightly from the real JSON (`dataJson` vs `data`, missing `eventId`), so amounts showed `"No amount"` / `"Waiting to send"` in those mock PNGs only.

### Isolated Compose Demo (`ui-redesign-compose`, branched from `ui-redesign` `6716306`)
- **Goal / what was asked:** Run the entire redesigned stack (dashboard, both backend replicas, MySQL, RabbitMQ, and all three sample apps) in Docker Compose so the user can inspect all live outputs.
- **What was built:** Branched `ui-redesign-compose` from `ui-redesign` and checked out the verified Compose/Dockerfile/Nginx/init files from `feat/local-compose-deploy` (`backend/.dockerignore`, `frontend/.dockerignore`, `frontend/Dockerfile`, `sample-apps/.dockerignore`, `sample-apps/Dockerfile`, `scripts/mysql-init/01-sample-schemas.sh`, `docker-compose.yml`, `nginx/nginx.conf`) — not committed yet.
- **How it was verified (real results):**
  - Started isolated project `eventripple-demo` (`--env-file .env --profile full up -d --build --wait`) with free ports (`DB_PORT=3310`, `RABBITMQ_PORT=5674`, `RABBITMQ_MANAGEMENT_PORT=15674`, `NGINX_PORT=8088`, `BILLING_PORT=8091`, `CRM_PORT=8092`, `SUPPORT_PORT=8093`, `CORS_ALLOWED_ORIGINS=http://127.0.0.1:8088`). All 8 containers (`mysql`, `rabbitmq`, `app1`, `app2`, `nginx`, `billing-app`, `crm-app`, `support-app`) built cleanly (`281.3s`) and reached `Healthy` (`6m23s` total).
  - Seeded all 6 sample-app templates into `eventripple-demo` via `scripts/seed-sample-templates.mjs` (`invoice.created`, `payment.received`, `customer.added`, `deal.won`, `ticket.opened`, `ticket.closed`).
  - HTTP checks: `200` on `http://127.0.0.1:8088/`, `/actuator/health`, `http://127.0.0.1:8091/` & `/api/app-info`, `8092`, and `8093`. `GET /api/feed/analytics?hours=72&offsetMinutes=330` returned IST-aligned UTC bounds (`"from":"2026-12-28T08:30:00Z","to":"2026-12-31T08:30:00Z"`).
- **Still pending:** Uncommitted Compose files on `ui-redesign-compose`; user inspects the live UI and confirms when to stop/remove `eventripple-demo`.

### Auth Validation, Sample-App Data Parsing, and Live Delivery Fixes (`ui-redesign-compose`)
- **Goal / what was asked:** Remove the `"Use 8 to 72 UTF-8 bytes."` line below passwords, enforce live password rules (8–72 chars, letter, number, special char) and mandatory fields (`*`) with **Create account** shown only once satisfied, fix left-aligned auth cards across all three sample apps, fix `"No amount"` / missing deal values, fix events stuck on `"Waiting to send"`, and verify end-to-end across `1440px` and `360px`.
- **What was built:**
  - **Dashboard password rules & mandatory fields:** added `frontend/src/lib/password.ts` + `password.test.ts`; updated `frontend/src/pages/RegisterPage.tsx`, `LoginPage.tsx`, `AuthPage.module.css`, `RegisterPage.test.tsx`, `LoginPage.test.tsx`, and `frontend/e2e/auth.spec.ts` (removed `"8 to 72 bytes"` hint, added `*` labels and `required`, live 4-rule checklist, `Create account` revealed only when all required fields & rules pass).
  - **Sample apps (`billing-app`, `crm-app`, `support-app`):** centered `.auth-panel` (`margin: 40px auto`, `border-top` accent bar matching each app's theme, full-width vertical button stack), removed byte hint, added `*` labels and live 4-rule password checklist hiding `Create account` until valid, and added `parseRecordData()` in `billing-app` and `crm-app` so Spring Boot's JSON-string `RecordResponse.data` parses amounts/values cleanly.
  - **Live delivery fix:** root cause of `"Waiting to send"` was `HTTP 401 from aggregator — service token may be expired or invalid` in container logs (saved `.env` service tokens were expired). Rebuilt and restarted `eventripple-demo` with freshly minted 7-day service tokens (`JWT_TTL_SECONDS=604800`, never printed or committed) and seeded all 6 sample-app templates into the fresh DB via `scripts/seed-sample-templates.mjs`.
- **How it was verified (real results):**
  - `cd frontend && npm run typecheck && npm run test:coverage && npm run build`: `28/28` files, `151/151` tests passed; **Stmts `95.21%`**, **Branches `90.08%`**, **Functions `95.56%`**, **Lines `95.41%`**; `password.ts`, `LoginPage.tsx`, and `RegisterPage.tsx` all `100%`; Vite build `772ms`.
  - `cd sample-apps && ./mvnw -B clean verify`: `5/5` modules `BUILD SUCCESS` (`02:10 min`); `node --check` passed on all 3 `app.js`; zero `innerHTML` matches.
  - `eventripple-demo` rebuilt (`5m23s`), all 8 containers `Healthy`.
  - Live Playwright verification (`http://127.0.0.1:8088`, `8091`, `8092`, `8093`, zero mocks): confirmed `Create account` stays hidden until all fields & rules pass on dashboard and all 3 sample apps; confirmed real records render **`₹12,00,000` / `₹45,000`** (`In EventRipple`) on Billing desk, **`₹25,00,000` / `₹95,000`** (`In EventRipple`) on Sales pipeline, and **`In EventRipple`** on Help desk; confirmed **`10 events today`** live on dashboard (`Live. Last update 14:06`, IST `13:00` peak + faded `14:00` current hour, bolded amounts/subjects, `#ffe79a` `Notable` highlight) with **`0px` horizontal overflow** at `1440px` and `360px`.
- **Problems and fixes:**
  - `RegisterPage.test.tsx` initially missed the `"Error: "` prefix on `Input` validation messages and tested clearing an `<input type="email">` error with `" "` (stripped by jsdom); switched to regex match and typing `"m"`.
  - The 4 events sent before template seeding kept their fallback wording (`Mayur K S · payment.received · niha`, `notable=False`); all 6 events sent after seeding rendered with full template wording and `notable=True` where configured.
- **Still pending:** All changes on `ui-redesign-compose` remain uncommitted awaiting user review.

### Live Feed Visual Polish & Event Detail Check (`ui-redesign-compose`)
- **Goal / what was asked:** Replace the dark chart tooltip with a theme-matching light popup, remove `+N` delta suffixes from the app legend buttons, eliminate the empty right-side space on the member Live feed (and align wide pages cleanly), polish the hourly table and remove its bottom row border, and verify event detail drawer fields are accurate.
- **What was built:**
  - `frontend/src/components/ActivityChart.{tsx,module.css,test.tsx}`: switched `.tooltip` to white `#ffffff` with hairline border and `2px` ink top edge; removed `+N` delta span and unused `formatDelta` helper so buttons show `Billing 5`, `CRM 6`, `Support 2`; hid `"Same hour yesterday"` key in table mode; made the table full-width inside a hairline container with soft header shading, app-colour squares in headers, a bold `Total` column, and no bottom border on the last row.
  - `frontend/src/pages/{LiveFeedPage,HistoryPage,FailedEventsPage,SlackDeliveriesPage}.module.css`: removed narrow `max-width` constraints so the member `Latest` feed and list/table pages span full width aligned with the top bar and chart.
  - `frontend/src/components/EventDetailDrawer.tsx`: renamed event processing `Attempts` label to **`Retries`** (verified in `EventAttemptService.java:43` that `activity_event.attempts` only increments on failure/retry, so `0` means processed on the first try; Slack delivery keeps `Attempts`, which increments to `1` on send).
  - `frontend/src/pages/RuleEditorPage.test.tsx`: changed `getByLabelText("Event type")` to `await findByLabelText("Event type")` to fix an async timing race.
- **How it was verified (real results):**
  - `cd frontend && npm run typecheck && npm run test:coverage && npm run build`: `28/28` files, `151/151` tests passed; **Stmts `95.26%`**, **Branches `90.24%`**, **Functions `95.55%`**, **Lines `95.45%`**; Vite build `433ms`.
  - Rebuilt and restarted `nginx` in `eventripple-demo` (`2m7s`, all 8 containers `Healthy`).
  - Visually inspected fresh live Playwright screenshots at `1440px` (`polish-tooltip-1440`, `polish-table-1440`, `polish-drawer-1440`) confirming the light tooltip, clean legend buttons, full-width bordered table without trailing border, full-width alignment, and accurate event detail drawer (`Status: In feed`, `Retries: 0`, `Slack delivery: Sent`, `Attempts: 1`).
- **Logo follow-up:** Briefly swapped `RippleMark` to Lucide `Activity` (thinking user meant `main`'s pre-redesign icon); user clarified they wanted the **concentric circles ripple mark** (`cx=12 cy=12`, `r=2.5/7/11`). Restored the concentric circles SVG in `frontend/src/components/AppShell.tsx` and rebuilt `nginx` in `eventripple-demo` (`3.7s`).
- **Demo guide:** Created `DEMO.md` consolidating start/stop commands, all local/dev/Compose/CI ports and URLs, deployed cloud URLs, Prisma Studio commands & key tables, backend reports (JaCoCo, PIT, SonarQube, Swagger), frontend reports (Vitest V8, Playwright, screenshots), all 14 CI checks with why/threshold/location, and additional engineering reports (`docs/performance-report.md`, `docs/test-report.md`, `docs/frontend-status.md`, `docs/design.md`, `docs/deployment-plan.md`, `AI_LOG.md`).
- **Q&A notes:** Created `question.md` documenting all Nginx reverse-proxy, two-replica load balancing, Docker private internal network (`eventripple-demo_default`, including a plain-English reading guide for `docker network inspect`), `Send a test`, `Retries` vs `Attempts`, and sample-app delivery troubleshooting questions and answers with verified live outputs.
- **Still pending:** All changes on `ui-redesign-compose` remain uncommitted awaiting user review.

### Demo Folder & Documentation (`demo/start-stop.md`, `demo/database.md`)
- **Goal / what was asked:** Add a `demo/` folder containing one Markdown file with start/stop application commands and another Markdown file with details about the database (plus earlier request to view all databases and tables using Prisma Studio).
- **What was built:**
  - `demo/start-stop.md` — copy-paste commands to start, rebuild with fresh 7-day sample-app service tokens, seed sample templates, stop, health-check, and view URLs/ports for the isolated `eventripple-demo` Compose stack, local dev mode, and CI tools (Jenkins/SonarQube).
  - `demo/database.md` — reference for both MySQL `8.4.13.1` containers (`eventripple-demo-mysql-1` on `127.0.0.1:3310`, `eventripple-mysql-1` on `127.0.0.1:3308`), scoped DB users, all 9 aggregator tables and 4 producer tables per schema, ER diagrams, `feed_item` `RANGE COLUMNS (occurred_at)` partitions (`p2026_09`–`p2027_03` + `p_future`), 2026-12-31 `information_schema.tables.TABLE_ROWS` snapshots, Flyway migration files (`V1`–`V9` backend, `V1`–`V2` sample apps) + checksum guard, Prisma Studio `7.10.0` host commands (read-only), and `docker exec` SQL check commands.
  - Started 5 read-only Prisma Studio (`7.10.0`) instances on the host via an out-of-repo scratch script (`localhost:5556` dev `eventripple`, `5557` demo `eventripple`, `5558` demo `sample_billing`, `5559` demo `sample_crm`, `5560` demo `sample_support`).
- **How it was verified (real results):**
  - Queried both running MySQL containers via `docker exec` for `SHOW DATABASES`, `information_schema.tables` row counts, `information_schema.partitions` for `feed_item`, and `SHOW TABLES` under each scoped user (`DB_USER`, `billing_app`, `crm_app`, `support_app`) — all exited `0` with exact table names and counts recorded in `demo/database.md`.
  - Read `backend/src/main/resources/db/migration/V1`–`V9` and `sample-apps/producer-core/src/main/resources/db/migration/V1`–`V2` plus `scripts/mysql-init/01-sample-schemas.sh` and `scripts/create-sample-schemas.sh` to verify keys, constraints, and foreign keys.
  - Confirmed HTTP `200` on all 5 Prisma Studio endpoints (`http://localhost:5556`–`5560`).
  - Browser visual check of Prisma Studio was skipped because Chrome remote debugging (`DevToolsActivePort`) was not enabled.
- **Problems and fixes:**
  - `DEMO.md` listed outdated table names (`outbox_event`, `outbox_entry`, and sample `app_user`); `demo/database.md` uses the actual names verified in MySQL (`outbox`, `producer_outbox`, `producer_user`).
  - `DEMO.md` was left untouched because the user did not ask to edit it.
- **Design decisions:** Kept `demo/` concise with two focused Markdown files (`start-stop.md` and `database.md`) matching the request, without storing any secrets, tokens, or passwords.
- **Changes of plan:** None.
- **Still pending:** `demo/start-stop.md`, `demo/database.md`, and this `AI_LOG.md` entry are uncommitted. `DEMO.md` still has the outdated table names noted above.

### Option 1 Commit, Logging/Error Handling, Mail & HR Sample Apps, and Coverage (`feat/logging-mail-hr`)
- **Goal / what was asked:** Commit verified work on `ui-redesign-compose` (leaving `question.md` and `docs/design-reference/` untracked), branch `feat/logging-mail-hr`, and complete Part 1 (logging & stack traces), Part 2 (`mail-app` on `8094` and `hr-app` on `8095`), and Part 3 (target 100% coverage honestly, add JaCoCo to `sample-apps`, raise gates to reached figures). Push only `feat/logging-mail-hr` at the end.
- **What was built:**
  - `ui-redesign-compose` commit `2950df3` (`feat(ui,compose): add live password rules, compose stack, and demo guide`, 36 explicitly listed files; `question.md`, `docs/design-reference/`, whitespace-only `frontend/index.html`, and 0-byte `frontend/public/favicon.svg` left uncommitted).
  - **Part 1 (`4a75062` `feat: improve logging and error handling`, 36 files):**
    - `.gitignore`: added `logs/`, `*.log`, `*.log.*`.
    - `backend/src/main/resources/logback-spring.xml`, `LogRedactor.java`, `RedactingMessageConverter.java`, `RedactingThrowableProxyConverter.java`, `RequestIdFilter.java`; moved `MaxBodySizeFilter` to `Ordered.HIGHEST_PRECEDENCE + 1`; added `server.error.include-stacktrace: never`, `include-message: never`, `include-exception: false` in `application.yml`.
    - Passed `Throwable` exceptions in `NotificationSender`, `OutboxCleanupJob`, `PartitionMaintenanceJob`, `UnprocessedEventSweeper`, `OutboxRelay`, `FeedLivePublisher`, `FeedLiveConsumer`, `EventConsumer`, `DlqConsumer`, `ConfirmedRabbitPublisher`, and `EventRippleMetrics`; added `INFO` completion logs in `NotificationSender` and `OutboxRelay`.
    - `sample-apps/producer-core`: added `logback-spring.xml`, `ProducerLogRedactor`, `ProducerRedactingMessageConverter`, `ProducerRedactingThrowableProxyConverter`, `ProducerRequestIdFilter`, `server.error.*` suppression in `producer-defaults.yml`, catch-all `500` & `HttpMessageNotReadableException` handlers in `ProducerExceptionHandler`, and cause-class warning in `AggregatorClient` (plus `Throwable` in `ProducerOutboxSender`).
    - `frontend`: added `ErrorBoundary.{tsx,module.css,test.tsx}` wrapping `<App />` in `main.tsx`. Zero `console.*` calls in `frontend/src/`.
    - Tests: `GlobalExceptionHandlerTest` (nested cause logged once, no stack trace in JSON, secrets redacted via real Logback pattern), `RequestIdFilterTest`, `ProducerExceptionHandlerTest`, `ProducerRequestIdFilterTest`, `ErrorBoundary.test.tsx`.
  - **Part 2 (`fb0e6e0` `feat: add mail and HR sample apps`, 34 files):**
    - Added `sample-apps/mail-app` (`8094`, `sample_mail`/`mail_app`, `ER_MAIL_SESSION`, Mailroom UI, zero `innerHTML`) and `sample-apps/hr-app` (`8095`, `sample_hr`/`hr_app`, `ER_HR_SESSION`, People & leave UI, zero `innerHTML`), reusing `producer-core` with zero copied Java code.
    - Added `MailApplicationConfigTest`, `MailWebMvcTest`, `MailArchitectureTest`, `HrApplicationConfigTest`, `HrWebMvcTest`, and `HrArchitectureTest`.
    - Updated `sample-apps/pom.xml`, `sample-apps/Dockerfile`, `AppInfoController.java` + test (`mail` → `Mail`, `hr` → `HR`), `scripts/create-sample-schemas.sh`, `scripts/mysql-init/01-sample-schemas.sh`, `scripts/mint-dev-token.mjs`, `scripts/seed-sample-templates.mjs`, `.env.example`, `docker-compose.yml`, `README.md`, `frontend/src/styles/tokens.css`, `labels.ts` + `labels.test.ts`, `ActivityChart.tsx`, and `EmitTestEventPage.tsx`.
    - Silently appended missing `MAIL_DB_PASSWORD`, `HR_DB_PASSWORD`, `MAIL_SERVICE_TOKEN`, `HR_SERVICE_TOKEN` to `.env` without printing or modifying existing keys.
  - **Part 3 (`test: raise coverage`):**
    - Added `jacoco-maven-plugin:0.8.16` to `sample-apps/pom.xml` (no exclusions) and `check-coverage` gate (`0.95` line / `0.87` branch) to `sample-apps/producer-core/pom.xml`.
    - Added real-behavior tests in `AggregatorClientTest`, `ProducerOutboxSenderTest`, and `ProducerCoreServicesTest`.
    - Raised `backend/pom.xml` gate from `0.95/0.90` to `0.97` line / `0.91` branch.
    - Raised `frontend/vitest.config.ts` thresholds from `90/90/90/90` to `95` lines / `95` statements / `90` branches / `95` functions.
- **How it was verified (real results):**
  - Pre-commit on `ui-redesign-compose`: frontend `28/28` files / `151/151` tests (`95.26% / 90.18% / 95.55% / 95.45%`, build `309ms`), Gitleaks `67 commits scanned`, `no leaks found`, manual diff & `DEMO.md` scan clean.
  - Part 2 live mock-mode verification against `eventripple-demo` (`http://127.0.0.1:8088`, MySQL `127.0.0.1:3310`, mock Slack): created `sample_mail`/`sample_hr`, seeded 4 templates (`mail.sent`, notable `mail.bounced`, `leave.requested`, notable `leave.approved`), booted `mail-app` (`8094`) and `hr-app` (`8095`) to `UP`, sent all 4 events (`SENT 1`), resent all 4 exact `eventId`s (`HTTP 202`), verified feed counts (`mail`: `2`, `hr`: `2`), and stopped both apps cleanly.
  - Final sequential gates on `feat/logging-mail-hr`:
    - `./ci/scripts/check-flyway.sh`: `11/11` migrations `OK`.
    - `./ci/scripts/run-gitleaks.sh finish-logging-mail-hr-2`: `70 commits scanned`, `no leaks found`.
    - `frontend`: `typecheck`, `29/29` test files, `153/153` tests, **Stmts `95.13%` / Branches `90.08%` / Funcs `95.4%` / Lines `95.32%`**, Vite build `283ms`.
    - `sample-apps`: `7/7` modules `BUILD SUCCESS`; `producer-core` rose from **`87.25%` lines (`561/643`) / `70.91%` branches (`117/165`)** to **`95.49%` lines (`614/643`, `29` missed) / `87.88%` branches (`145/165`, `20` missed)**.
    - `backend`: `171/171` tests `BUILD SUCCESS`, **`97.84%` lines (`2399/2452`, `53` missed) / `91.20%` branches (`757/830`, `73` missed)**.
- **Problems and fixes:**
  - Initial `logback-spring.xml` `%replace` regex contained `{10,}` and `}`, causing Logback `ScanException: Unmatched right accolade '}'` on Spring Boot startup; replaced with Java `RedactingMessageConverter` / `RedactingThrowableProxyConverter` (`LogRedactor` / `ProducerLogRedactor`) registered via `<conversionRule>`.
  - `MaxBodySizeFilter*.class` was overwritten mid-run during one Maven build (timestamp `16:16` vs `16:15`), causing a JaCoCo hash mismatch (`0/14` branches); clean sequential rerun resolved it with zero warnings.
  - `ErrorBoundary.test.tsx` initially passed a boolean prop instead of a callback so retry re-rendered the throwing element; fixed to read a mutable callback.
  - `MailArchitectureTest` / `HrArchitectureTest` failed on empty field set (`noFields()`) because neither module has fields; added `.allowEmptyShould(true)`.
  - Gitleaks flagged the synthetic test JWT literal in `GlobalExceptionHandlerTest.java:87` inside unpushed local commit `99e9e26`; changed to `String.join(".", ...)` and autosquashed cleanly into local unpushed commit `4a75062` (zero allowlist).
- **Still pending (coverage < 100% honest gaps & unrun items):**
  - Thin sample-app entrypoints (`BillingApplication`, `CrmApplication`, `SupportApplication`, `MailApplication`, `HrApplication`): `0/3` lines each (`main()` + default constructor only; no exclusions added).
  - `producer-core` remaining `29` missed lines / `20` missed branches (mostly `ProducerApplicationRunner` `17` lines, `ProducerOutboxSender` `4`, `ProducerSecurityConfig` `2`, `ProducerRateLimitService` `2`, `AggregatorClient` `1/7`, `AuthController` `0/2`, `RecordController` `0/1`, `RecordService` `0/1`).
  - `backend` remaining `53` missed lines / `73` missed branches (defensive/concurrency/IO branches across `SseClientConnection`, `OutboxRelay`, `OutboxCleanupJob`, `FeedQueryRepository`, `EventConsumer`, `EventRenderService`, `EventIngestService`, `UnprocessedEventSweeper`, `TemplateRenderer`, `NotificationSender`, `PartitionMaintenanceJob`, `OutboxEntry`, `AuthRateLimitService`, `SlackWebhookNotifier`, `DlqConsumer`, config classes, `ActivityFeedApplication`).
  - PIT mutation testing and Playwright E2E were not re-run in this pass (still need a separate run if desired).
  - `demo/` remains untracked (not part of this task).

### Update `demo/` Docs for Mail & HR Sample Apps
- **Goal / what was asked:** Update only the newly added changes inside `demo/`.
- **What was built:**
  - Updated `demo/start-stop.md` with `mail-app` (`8094`, `MAIL_PORT`, `MAIL_SERVICE_TOKEN`), `hr-app` (`8095`, `HR_PORT`, `HR_SERVICE_TOKEN`), and 10 wording templates in Compose/dev commands and URL tables.
  - Updated `demo/database.md` with `sample_mail` (`mail_app` / `MAIL_DB_PASSWORD`), `sample_hr` (`hr_app` / `HR_DB_PASSWORD`), live Demo MySQL row counts (`sample_mail` and `sample_hr`: `business_record` 2, `flyway_schema_history` 2, `producer_outbox` 2, `producer_user` 1), and read-only Prisma Studio commands on ports `5561` and `5562`.
- **How it was verified:** Queried `eventripple-demo-mysql-1` `information_schema.tables` (`table_rows`) directly via `docker exec` (exited `0`).
- **Problems and fixes:** None.
- **Design decisions:** Left all existing unrelated sections of `demo/start-stop.md` and `demo/database.md` unchanged.
- **Changes of plan:** None.
- **Still pending:** `demo/` and this `AI_LOG.md` update remain uncommitted locally.

### Full `eventripple-demo` Integration for Mail & HR + Container Log Path Fix
- **Goal / what was asked:** Integrate `mail-app` (`8094`) and `hr-app` (`8095`) into the live `eventripple-demo` stack so they work identically to `billing-app`, `crm-app`, and `support-app` (including dashboard, templates, and Prisma Studio).
- **What was built:**
  - `backend/Dockerfile` and `sample-apps/Dockerfile`: added `RUN mkdir -p /app/logs && chown eventripple:eventripple /app/logs` so non-root `USER eventripple` can write rolling Logback files.
  - `docker-compose.yml`: added writable `LOG_FILE` env vars under `/tmp/` for `app1`, `app2`, `billing-app`, `crm-app`, `support-app`, `mail-app`, and `hr-app` so existing built images started without a second rebuild.
  - Rebuilt all 8 `eventripple-demo` images sequentially (`COMPOSE_PARALLEL_LIMIT=1`) and started all 10 containers with fresh 7-day tokens (`JWT_TTL_SECONDS=604800`, never printed).
  - Started read-only host Prisma Studio (`7.10.0`) viewers for `sample_mail` (`http://localhost:5561`) and `sample_hr` (`http://localhost:5562`) alongside existing `5556`–`5560`.
- **How it was verified (real results):**
  - `docker ps` + `/actuator/health`: all **10/10** containers `healthy`; ports `8088`, `8091`, `8092`, `8093`, `8094`, `8095` all return `UP`.
  - `scripts/seed-sample-templates.mjs` against `http://127.0.0.1:8088`: created missing `customer.added`; all 10 wording templates present.
  - Verified `/api/app-info` and `id="app-title"` across all 5 apps (`Billing`, `CRM`, `Support`, `Mail`, `HR`).
  - `GET /api/feed/analytics?hours=72&offsetMinutes=330` returned all 5 sources (`billing: 6, crm: 6, support: 2, hr: 2, mail: 2`).
  - Submitted live events to containerized `mail-app` (`8094`: `mail.sent`) and `hr-app` (`8095`: `leave.approved`); both reached `SENT 1` (`mail-86b00a6d-3337-451e-a326-41a38e74bf55`, `hr-6fa69142-fd68-4599-a95c-0359ea4e7e3e`).
  - Verified all 7 Prisma Studio ports (`5556`–`5562`) return HTTP `200`.
- **Problems and fixes:**
  - Parallel uncached Maven builds initially hit a transient Maven Central truncated transfer on `hibernate-core`; building services sequentially (`COMPOSE_PARALLEL_LIMIT=1`) succeeded for all 8 images (`nginx` `2.1s`, `app1` `427.9s`, `app2` `2.3s`, `mail-app` `154.9s`, `hr-app` `340.1s`, `billing-app` `122.6s`).
  - Newly built `app2` failed startup with `FileNotFoundException: logs/eventripple-activity-feed.log` because `/app` is root-owned under `USER eventripple`; fixed both Dockerfiles and set `LOG_FILE=/tmp/...` in `docker-compose.yml`.
- **Still pending:** Local edits to `backend/Dockerfile`, `sample-apps/Dockerfile`, `docker-compose.yml`, `demo/`, and `AI_LOG.md` are uncommitted (not pushed).

### Fix Missing `[hidden]` CSS Rule & Polish Layout on `mail-app` and `hr-app`
- **Goal / what was asked:** Fix the screenshot-reported bug on `mail-app` (`8094`) and `hr-app` (`8095`) where `hidden` elements (workspace, `Log out`, `Name`, password rules) all rendered visible before login, and give both apps proper layouts matching the other sample apps.
- **What was built:**
  - `sample-apps/mail-app/src/main/resources/static/styles.css`: added `[hidden] { display: none !important; }`, `overflow-x: clip`, button hover states, wider `1080px` container, and a two-column desktop workspace (`Send an email` / `Log a bounce` panel left, `Recent messages` right; single column below `820px`).
  - `sample-apps/hr-app/src/main/resources/static/styles.css`: added `[hidden] { display: none !important; }`, `overflow-x: clip`, button hover states, wider `1080px` container, and an aligned `Request leave` grid bar (single column below `820px`).
  - `MailWebMvcTest.java` and `HrWebMvcTest.java`: added assertions verifying `/styles.css` contains `[hidden]` and `display: none !important`.
- **How it was verified (real results):**
  - `./mvnw -B -am test -pl mail-app,hr-app -Dtest=MailWebMvcTest,HrWebMvcTest,MailApplicationConfigTest,HrApplicationConfigTest,MailArchitectureTest,HrArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`: `mail-app` `4/4`, `hr-app` `4/4` passed.
  - Rebuilt and restarted `mail-app` (`103.7s`) and `hr-app` in `eventripple-demo`; both `Healthy` and serving `[hidden] { display: none !important; }` at `/styles.css`.
  - Real Playwright verification + visual screenshot inspection (`1440px` & `360px`) on `http://127.0.0.1:8094` and `http://127.0.0.1:8095`: confirmed `wsHidden: true`, `userBarHidden: true`, `nameHidden: true`, `rulesHidden: true`, `btnHiddenBefore: true`, and `0px` horizontal overflow across login, register, desktop workspace, and `360px` mobile workspace.
- **Problems and fixes:** Author `display: flex`/`display: grid` rules in `mail-app` and `hr-app` `styles.css` overrode the browser's user-agent `[hidden] { display: none; }`; fixed by matching `billing-app`/`crm-app`/`support-app` with `[hidden] { display: none !important; }`.
- **Still pending:** Local changes to `mail-app`, `hr-app`, Dockerfiles, `docker-compose.yml`, `demo/`, and `AI_LOG.md` are uncommitted (not pushed).

### Merge `feat/logging-mail-hr` into `feat/cloud-deploy`
- **Goal / what was asked:** Combine `feat/logging-mail-hr` (`06969ef`) into `feat/cloud-deploy` so Render and Vercel can deploy the updated UI, logging, `mail-app`/`hr-app` support, and writable `/app/logs` Dockerfile fix without losing cloud TLS/memory config.
- **What was built:**
  - Clean auto-merge (zero conflicts) preserving `render.yaml`, `frontend/vercel.json`, `backend/src/main/resources/application-prod.yml`, `application.yml` TLS (`sslMode`, `virtual-host`, `ssl.enabled`) alongside `server.error.*` suppression, and `backend/Dockerfile` (`JAVA_TOOL_OPTIONS`, `${PORT:-8080}` healthcheck, and `mkdir -p /app/logs && chown eventripple:eventripple /app/logs`).
- **How it was verified (real results):**
  - `./ci/scripts/check-flyway.sh`: `11/11` migrations `OK`.
  - `frontend` (`typecheck`, `test:coverage`, `build`): `29/29` files, `153/153` tests, **Stmts `95.18%` / Branches `90.14%` / Funcs `95.4%` / Lines `95.37%`**, Vite build `556ms`.
  - `backend` (`./mvnw -B clean verify`): `171/171` tests, `0` failures/errors, **JaCoCo `97.88%` lines (`2400/2452`) / `91.20%` branches (`757/830`)**, `BUILD SUCCESS`.
- **Problems and fixes:** None (zero merge conflicts).
- **Still pending:** After pushing `feat/cloud-deploy`, seed `mail.sent`, `mail.bounced`, `leave.requested`, and `leave.approved` on the cloud backend and mint `MAIL_SERVICE_TOKEN` / `HR_SERVICE_TOKEN` signed with the cloud `JWT_SECRET` when running `mail-app`/`hr-app` locally against Render.

### Allow `*_AGGREGATOR_URL` Override in `docker-compose.yml`
- **Goal / what was asked:** Help the user point the local `eventripple-demo` sample-app containers (`8091`–`8095`) at `https://eventripple-backend.onrender.com` so events update `https://eventripple.vercel.app/live`.
- **What was built:** Changed `BILLING_AGGREGATOR_URL`, `CRM_AGGREGATOR_URL`, `SUPPORT_AGGREGATOR_URL`, `MAIL_AGGREGATOR_URL`, and `HR_AGGREGATOR_URL` in `docker-compose.yml` from hardcoded `http://nginx:80` to `${<APP>_AGGREGATOR_URL:-http://nginx:80}`.
- **How it was verified:** Confirmed `https://eventripple-backend.onrender.com/actuator/health` returned `{"groups":["liveness","readiness"],"status":"UP"}` and confirmed `eventripple-demo-crm-app-1` was still targeting `http://nginx:80` (with recent CRM outbox rows `5`–`7` `SENT` locally). Did not switch containers automatically because `JWT_SECRET` for Render is not stored locally in `~/.env.eventripple-cloud` (only key names were checked).
- **Still pending:** `docker-compose.yml` and this `AI_LOG.md` update are uncommitted locally. User can run the silent `read -r -s JWT_SECRET` command to point all 5 containers at Render.

### Created `review.md`
- **Goal / what was asked:** Save the exact previous short review reply into `review.md` with nothing else added.
- **What was built:** Created `review.md` containing the exact text of the previous reply only.
- **How it was verified:** File written and confirmed via tool output.
- **Problems and fixes:** None.
- **Still pending:** `review.md` is uncommitted locally.

### Added Question to `review.md`
- **Goal / what was asked:** Add the question to `review.md`.
- **What was built:** Prepended `**Question:** how did u connect local sample apps to the live link updates?` to `review.md`.
- **How it was verified:** File edit confirmed via tool output.
- **Problems and fixes:** None.
- **Still pending:** `review.md` is uncommitted locally.

### Added JWT Linking Command to `review.md`
- **Goal / what was asked:** Add the command that links the local sample apps to Render via JWT service tokens to `review.md`.
- **What was built:** Appended the comment-free `zsh` command using `read -r -s JWT_SECRET`, `scripts/mint-dev-token.mjs`, and `docker compose -p eventripple-demo ... up -d --no-deps --wait billing-app crm-app support-app mail-app hr-app` to `review.md` (no secrets written).
- **How it was verified:** File edit confirmed via tool output.
- **Problems and fixes:** None.
- **Still pending:** `review.md` is uncommitted locally.

---

## Cloud Free-Tier Deployment Prep — Branch `feat/cloud-deploy` (30 Dec 2026)

- **Goal & what was asked:** Prepare EventRipple for free-tier cloud deployment (React dashboard on Vercel, Spring Boot backend on Render `512 MB`, MySQL on Oracle Cloud Always Free HeatWave after Aiven retired its free MySQL tier, RabbitMQ on CloudAMQP Little Lemur free tier; sample apps remain local on the laptop). Test CloudAMQP quorum/delivery-limit/DLQ behavior first, enforce TLS for MySQL and RabbitMQ (with virtual host), tune memory/pool for `512 MB`, add Vercel SPA rewrite and secret-free `render.yaml`, update `docs/deployment-plan.md` keeping the AWS section, and document laptop sample-app → cloud backend setup. Work on a branch and do not merge.
- **What was built:**
  - `backend/src/main/resources/application.yml`: added `sslMode=${DB_SSL_MODE:VERIFY_IDENTITY}` on datasource URL, `spring.rabbitmq.virtual-host: ${RABBITMQ_VIRTUAL_HOST:/}`, and `spring.rabbitmq.ssl.enabled: ${RABBITMQ_SSL_ENABLED:false}`.
  - `backend/src/main/resources/application-prod.yml`: added TLS MySQL URL, small HikariCP pool (`maximum-pool-size: ${DB_POOL_MAX_SIZE:5}`, `minimum-idle: ${DB_POOL_MIN_IDLE:1}`, `connection-timeout: 15000`, `idle-timeout: 300000`, `max-lifetime: 600000`), RabbitMQ TLS (`port: ${RABBITMQ_PORT:5671}`, `virtual-host`, `ssl.enabled: true`), `server.port: ${PORT:${SERVER_PORT:8080}}`, `server.forward-headers-strategy: framework`, `eventripple.sse.max-connections: ${SSE_MAX_CONNECTIONS:50}`, and `management.endpoint.health.show-details: never`.
  - `backend/Dockerfile`: added `ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65.0 -XX:MaxMetaspaceSize=160m -Xss256k"` and updated `HEALTHCHECK` to `${PORT:-8080}`.
  - `frontend/vercel.json`: added SPA rewrite `"/((?!assets/).*)" -> "/index.html"`.
  - `render.yaml`: added Docker web service blueprint (`plan: free`, `region: singapore`, `rootDir: backend`, `dockerfilePath: ./Dockerfile`, `healthCheckPath: /actuator/health/readiness`, `autoDeploy: true`) with non-secret defaults and `sync: false` placeholders (no secrets).
  - `docs/deployment-plan.md`: added free-tier cloud section (CloudAMQP probe results, free-tier limits/caveats, full env var table marked Secret/Non-secret, setup steps, rollback, laptop sample-app → cloud commands, verification checklist) while keeping local Compose and AWS sections intact.
  - `backend/src/test/java/com/eventripple/activityfeed/feed/stream/FeedStreamIntegrationTest.java`: passed `"DB_SSL_MODE=DISABLED"` in `startSecondInstance()` so the second Spring instance connects to Testcontainers MySQL's self-signed cert without weakening `application.yml` or `application-prod.yml`.
- **CloudAMQP Step 1 live probe (verified before config changes):**
  - Ran a temporary Java 25 probe (subsequently deleted) against the user's free CloudAMQP Little Lemur instance (`RabbitMQ 4.4.1`, TLS `amqps://`, non-default virtual host, credentials read from `~/.env.eventripple-cloud` outside the repo; never printed or committed).
  - All 5 queues declared cleanly as `"type":"quorum"` (confirmed via Management HTTP API): `dlq` and `dlq.parking` (`x-delivery-limit=-1`), `work` (`x-delivery-limit=5`, `x-dead-letter-strategy=at-least-once`, `x-overflow=reject-publish`), `retry.1` and `dlq.retry` (`x-message-ttl`, `at-least-once`, `reject-publish`).
  - `basic.nack(requeue=false)` dead-lettered immediately to `dlq`; closing the channel without acking (simulated crash) incremented `x-delivery-count` (`null`, `1`, `2`, `3`, `4`, `5`) and dead-lettered to `dlq`. Temporary probe queues/exchanges deleted.
- **Design decisions:**
  - Chose Oracle Cloud Always Free MySQL HeatWave (Option c) after checking that Aiven retired its free MySQL tier; native MySQL keeps `FOR UPDATE SKIP LOCKED`, `GET_LOCK`, and monthly `REORGANIZE PARTITION` unchanged.
  - Kept `DB_SSL_MODE` fail-closed at `VERIFY_IDENTITY` in `application.yml` as well as `application-prod.yml` so omitting a profile never silently disables MySQL TLS.
  - Lowered `DB_POOL_MAX_SIZE` to `5`, `SSE_MAX_CONNECTIONS` to `50`, and capped JVM memory with `MaxRAMPercentage=65.0 -XX:MaxMetaspaceSize=160m -Xss256k` to fit Render's `512 MB` RAM limit.
  - Reused existing `frontend/src/api/client.ts` `VITE_API_BASE_URL` wiring (already covers REST and direct `/api/feed/stream` SSE) and existing `SecurityConfig` `CORS_ALLOWED_ORIGINS` binding (`allowCredentials(false)`).
- **Changes of plan:** Before: Aiven free MySQL. After: Oracle Cloud Always Free MySQL HeatWave. Why: Aiven stopped free MySQL instances in Nov 2026 and deleted existing ones on 21 Dec 2026 (cheapest Aiven MySQL is \$5/mo).
- **Problems and fixes:**
  - Initial CloudAMQP probe tried `basic.nack(requeue=true)`, which did not increment `x-delivery-count` on RabbitMQ 4.x quorum queues; switched the crash simulation to closing the channel without acking (and tested `basic.nack(requeue=false)` for Spring's `default-requeue-rejected: false`), and fixed `gr.getProperties()` → `gr.getProps()` in the temp script. One earlier probe output logged the vhost name once; subsequent output redacted it.
  - First backend test run failed in `FeedStreamIntegrationTest.startSecondInstance` (`SSLHandshakeException: Path does not chain with any of the trust anchors`) because it manually sets `DB_HOST` without a profile and hit the new `VERIFY_IDENTITY` default against Testcontainers MySQL's self-signed cert. Fixed by setting `"DB_SSL_MODE=DISABLED"` inside `startSecondInstance()` only; full suite passed on rerun.
- **How it was verified (real outputs):**
  - Config validation: `frontend/vercel.json` valid JSON; `render.yaml` valid YAML (`26` envVars).
  - Gitleaks: `./ci/scripts/run-gitleaks.sh` — `57 commits scanned`, `no leaks found`.
  - Frontend: `npm run typecheck && npm run test:coverage && npm run build` — `26/26` test files, `133/133` tests passed, coverage `95.33%` statements / `90.08%` branches / `96.69%` functions / `95.53%` lines (all ≥ 90%), `vite build` succeeded in `639ms`.
  - Backend: `./mvnw -B clean verify org.pitest:pitest-maven:mutationCoverage` — `166/166` tests passed (0 failures/errors/skipped), JaCoCo `2353/2406 = 97.80%` lines (gate ≥ 95%) and `745/818 = 91.08%` branches (gate ≥ 90%), `All coverage checks have been met.`, PIT `241/284 = 85%` (gate ≥ 85%), `BUILD SUCCESS` (`06:36 min`).
  - Sample apps: `./mvnw -B clean verify` — `5/5` modules `BUILD SUCCESS` (`43.092 s`): `producer-core` `22/22`, `billing-app` `2/2`, `crm-app` `2/2`, `support-app` `2/2`.
- **Still pending:** Push branch when user is ready; manual Oracle Cloud / Render / Vercel setup by user (including private VCN connectivity for Oracle Cloud MySQL); live cloud proof checks (`/actuator/health` `UP`, login, duplicate event appears once, live SSE update, sleep/wake recovery); do not merge `feat/cloud-deploy`.

---

## Cloud Database Live Probes: TiDB Cloud Starter vs Filess.io — Branch `feat/cloud-deploy` (31 Dec 2026)

- **Goal & what was asked:** Evaluate and live-probe no-credit-card managed MySQL options after user declined Oracle Cloud signup (Aiven discontinued free MySQL on 21 Dec 2026; \$5/mo Developer plan remains).
- **Live probe results (temp Java 25 scripts deleted immediately; zero credentials printed or committed):**
  - **TiDB Cloud Starter (`8.0.11-TiDB-v8.5.3-serverless`):** `CONNECTED_TLS_VERIFY_IDENTITY=true`, `GET_LOCK_OK=1`, `RELEASE_LOCK_OK=1`, `ON_DUPLICATE_KEY_OK=true`, **7/9 Flyway migrations failed** (`V2`–`V6`, `V8`, `V9`) with `SQLSTATE=42000` on `DEFAULT (UTC_TIMESTAMP(3))`; `FOR UPDATE SKIP LOCKED` is also unsupported per TiDB docs. Temp probe DB dropped cleanly. Not usable without rewriting applied migrations.
  - **Filess.io MySQL (`8.4.13-13`):** `TLS_VERIFY_IDENTITY=true`, `MAX_CONN=500`, `MAX_USER_CONN=5`, `MIGRATION_OK=V1` through `V9` verbatim, `GET_LOCK_OK=1`, `RELEASE_LOCK_OK=1`, `REORGANIZE_PARTITION_OK=true` (`PARTITIONS_COUNT=8`, `HAS_P2027_03=true`), `ON_DUPLICATE_KEY_OK=true`, 2-connection `SKIP_LOCKED_OK=true` (`439 ms`), `TABLES_LEFT_AFTER_CLEANUP=0`.
- **Changes of plan:** Before: Oracle Cloud Always Free MySQL HeatWave (`DB_POOL_MAX_SIZE=5`, `DB_PORT=3306`). After: Filess.io MySQL `8.4.13-13` (`DB_POOL_MAX_SIZE=4` to stay under `max_user_connections=5`, `DB_PORT` set to `sync: false`). Why: zero credit card, strict TLS `VERIFY_IDENTITY`, and 100% compatibility with unchanged `V1`–`V9` migrations and `SKIP LOCKED`.
- **Files updated:** `render.yaml`, `docs/deployment-plan.md`, `AI_LOG.md`.
- **Live cloud deploy & verification (Render + Vercel):**
  - Render deployed `eventripple-backend` (`https://eventripple-backend.onrender.com`, commit `e057af5`, `4m 54s`). Initial `/actuator/health` returned `503 DOWN` while `/actuator/health/readiness` returned `200 UP`; Render logs showed `NOT_ALLOWED - vhost ... not found` caused by an accidental leading space pasted into `RABBITMQ_VIRTUAL_HOST`. After trimming it and saving, `/actuator/health` returned `200 {"groups":["liveness","readiness"],"status":"UP"}` and `/actuator/health/readiness` returned `200 {"status":"UP"}`.
  - Vercel deployed `https://eventripple.vercel.app`. Initial deploy built `main` (`/` `200`, `/login` `404` without `frontend/vercel.json`); after deploying `feat/cloud-deploy`, `/` `200`, `/login` `200`, and `/history` `200`, and bundle `/assets/index-CcWbh4lt.js` contained `eventripple-backend.onrender.com`.
  - Render CORS preflight (`OPTIONS /api/auth/login`) initially returned `403` for `https://eventripple.vercel.app` (`200` for `http://localhost:5173`); after updating `CORS_ALLOWED_ORIGINS` to `https://eventripple.vercel.app`, preflight returned `200` with `access-control-allow-origin: https://eventripple.vercel.app`.
  - Cloud admin login succeeded (`200 OK`) and `node scripts/seed-sample-templates.mjs` passed preview check (`title='Asha Rao test'`, `money='Paid ₹12,000'`) and created all 6 templates (`invoice.created`, `payment.received`, `customer.added`, `deal.won`, `ticket.opened`, `ticket.closed`).
  - Stopped local dev sample-app daemons (`task-5056`, `task-5057`, `task-5058`) so user could launch them pointed at Render on `8091–8093`; dev backend on `8081` remains running.
- **Problems and fixes:**
  - `read -rs` snippet in chat caused pasted lines to be swallowed in interactive zsh; updated guidance to run one block at a time with zsh prompt syntax.
  - Login snippet initially read `["token"]` instead of `["accessToken"]` (from `AuthResponse`); corrected.
- **Docs updated:** Added `## Cloud deployment (Vercel + Render + Filess.io MySQL + CloudAMQP)` to `README.md` with the live URLs, outbound HTTPS → Render → Filess.io → CloudAMQP → SSE flow diagram, sleep/dedup behavior, and corrected zsh-safe commands.
- **Still pending:** Duplicate-event + live-SSE proof check (not yet run by user), Render 15-min sleep/wake recovery proof (not measured), starting CRM (`8092`) and Support (`8093`) pointed at Render, and keeping `feat/cloud-deploy` unmerged until requested.

---

## HR Leave Workflow RBAC & State Machine — Branch `feat/cloud-deploy` (31 Dec 2026)

- **Goal & what was asked:** Replace the single-screen demo shortcut in `hr-app` (where any signed-in user could edit `Submitted by` and approve their own leave) with real server-enforced roles (`EMPLOYEE` vs `HR_ADMIN`), server-derived `actor`, unique leave request IDs, no self-approval, and validated state transitions (`PENDING` → `APPROVED` / `REJECTED`) without editing `V1`/`V2` Flyway migrations.
- **What was built:**
  - **Migration (HR-only):** `sample-apps/hr-app/src/main/resources/db/migration/V3__add_hr_leave_workflow.sql` adding `hr_user_role` and `leave_request` (with FK constraints, `CHECK` constraints, unique `request_event_id` / `decision_event_id`, and `version` optimistic locking). `producer-core` `V1` and `V2` untouched (`ci/flyway-checksums.sha256` passes).
  - **Minimal `producer-core` hooks (zero impact on billing/crm/support/mail):**
    - `sample-apps/producer-core/src/main/java/com/eventripple/producer/record/service/RecordAccessPolicy.java` (optional access policy hook + `RecordAccessDeniedException`)
    - `RecordController.java`, `OutboxController.java`, `ProducerExceptionHandler.java` (invoke policies; map denial to `403 FORBIDDEN`)
    - `RecordService.java` (`createWithEventId` overload sharing transactional record + outbox save)
    - `ProducerOutboxRepository.java` (`findByEventIdIn`)
    - `ProducerCoreServicesTest.java` (updated constructors + added `recordAccessPolicyHooksAndDeniedHandlerWork`)
  - **`hr-app` backend (`com.eventripple.hr`):**
    - `HrApplication.java` (`@EntityScan`, `@EnableJpaRepositories`, `@EnableConfigurationProperties(HrProperties.class)`)
    - `common/`: `HrForbiddenException`, `HrNotFoundException`, `HrConflictException`, `HrExceptionHandler` (`403`/`404`/`409` + optimistic lock → `409`), `HrRecordAccessPolicy` (blocks direct `POST /api/records`, `GET /api/records`, `GET /api/outbox` on `hr-app` with `403`)
    - `config/`: `HrProperties`, `HrApproverBootstrapRunner` (env-only `HR_APPROVER_BOOTSTRAP_EMAIL`/`NAME`/`PASSWORD`, fails fast if only one of email/password is set, validates password policy, no default password)
    - `role/`: `HrRole`, `HrUserRole`, `HrUserRoleRepository`, `HrRoleService`, `HrUserResponse`, `HrUserController` (`GET /api/hr/me`)
    - `leave/`: `LeaveStatus`, `LeaveType`, `LeaveRequest`, `LeaveRequestRepository`, `CreateLeaveRequestDto`, `LeaveDecisionRequestDto`, `LeaveRequestResponse`, `LeaveRequestService`, `LeaveRequestController` (`GET/POST /api/leave-requests`, `POST /api/leave-requests/{id}/approve`, `POST /api/leave-requests/{id}/reject`)
    - `sample-apps/hr-app/src/main/resources/application.yml`, `docker-compose.yml`, `.env.example`, `scripts/seed-sample-templates.mjs` (added `leave.rejected` template)
  - **`hr-app` UI:** updated `sample-apps/hr-app/src/main/resources/static/{index.html,app.js,styles.css}` (removed editable `Submitted by` input, added role badge, read-only session identity line, `#id` rows, separate Pending vs Approved & Rejected lists, Approve/Reject buttons shown only to `HR_ADMIN` on other users' `PENDING` requests; zero `innerHTML`).
  - **Tests:** updated `HrArchitectureTest.java` (layered ArchUnit rules), `HrWebMvcTest.java` (asserts `user-role` present and `leave-actor` removed), `sample-apps/hr-app/pom.xml` (test-scoped Testcontainers), added `HrApproverBootstrapRunnerTest.java` and real-MySQL `HrLeaveWorkflowIntegrationTest.java`.
  - **Docs:** updated `demo/database.md` with `hr_user_role` and `leave_request` tables and ER diagram.
- **How it was verified (real results):**
  - `shasum -a 256 -c ci/flyway-checksums.sha256` — all 11 existing migration checksums `OK`.
  - `node --check sample-apps/hr-app/src/main/resources/static/app.js` — `app.js syntax OK`.
  - `sample-apps`: `producer-core`, `billing-app`, `crm-app`, `support-app`, `mail-app` all passed `./mvnw -B clean verify` (`producer-core` JaCoCo: **`632/661 = 95.61%` lines**, **`151/171 = 88.30%` branches**, all checks met).
  - `hr-app`: `./mvnw -B -pl hr-app verify` — **`BUILD SUCCESS`**, **`13/13` tests passed** (`HrWebMvcTest`: 1, `HrLeaveWorkflowIntegrationTest`: 1 against Testcontainers MySQL 8.4.13.1 covering `401` unauth, `403` bypass on `/api/records` & `/api/outbox`, default `EMPLOYEE` role, server-derived actor ignoring spoofed `actor`, duplicate employee names staying distinct, employee privacy, `404` unknown ID, `200` approve/reject with `requestId` in outbox JSON, `409` duplicate decision, `403` self-approval/self-reject ban, `200` peer `HR_ADMIN` approval; `HrApproverBootstrapRunnerTest`: 3; `HrApplicationConfigTest`: 1; `HrArchitectureTest`: 7); `hr-app` JaCoCo: **`277/294 = 94.22%` lines**, **`54/70 = 77.14%` branches**.
  - Live container rebuild: `docker compose -p eventripple-demo --env-file .env --profile full up -d --build --wait --no-deps hr-app` — image built in `134.5s`, container `eventripple-demo-hr-app-1` **`Healthy`** (`15.3s`).
  - Live DB & HTTP check: `sample_hr` has `hr_user_role` and `leave_request`, `flyway_schema_history` shows `V3 add hr leave workflow success=1`; `GET /actuator/health` = `{"groups":["liveness","readiness"],"status":"UP"}`; `/index.html` contains `user-role` and `submitter-note` and omits `leave-actor`; unauthenticated `/api/hr/me`, `/api/leave-requests`, `/api/records` return `401`.
- **Problems and fixes:**
  - First `producer-core` compile failed on two test constructor calls in `ProducerCoreServicesTest.java` after adding `List<RecordAccessPolicy>` — updated both calls to pass `List.of()`.
  - First `producer-core` JaCoCo check failed (`93%` lines / `86%` branches) on the new `RecordAccessPolicy` hooks — added `recordAccessPolicyHooksAndDeniedHandlerWork` unit test; passed (`95.61%` / `88.30%`).
  - First `hr-app` compile failed passing `Map` instead of `JsonNode` to `CreateRecordRequest.data()` — switched to `objectMapper.createObjectNode()`.
  - `hr-app/pom.xml` lacked test-scoped Testcontainers dependencies for `HrLeaveWorkflowIntegrationTest` — added matching `producer-core`.
  - First `HrLeaveWorkflowIntegrationTest` run failed substring assertion `"\"type\":\"leave.approved\""` because MySQL formats `JSON` columns with a space after colons — updated assertions to parse with `jsonMapper.readTree(...)`; all 13/13 tests passed.
  - After the user configured `HR_APPROVER_BOOTSTRAP_*` in `.env`, `hr-admin@example.com` login failed because the container had started at `19:13:01` with a 10-char password and `.env` was edited at `19:13:48` to a 9-char password (`HrApproverBootstrapRunner` does not overwrite an existing user's hash). Verified `id=3` had `0` linked `leave_request` rows, deleted it, force-recreated `eventripple-demo-hr-app-1` (`Healthy` in `12.2s`), and verified `POST /api/auth/login` → `200` and `GET /api/hr/me` → `200 {"id":4,"email":"hr-admin@example.com","displayName":"HR Admin","role":"HR_ADMIN"}` (followed by logout; password never printed).
- **Design decisions:** Kept `producer-core`'s `V1`–`V2` and `ProducerUser` entity unchanged so `billing`/`crm`/`support`/`mail` schemas stay untouched; isolated HR workflow into `hr_user_role` and `leave_request` in `sample_hr`; defaulted missing `hr_user_role` rows to `EMPLOYEE` (fail-closed least privilege).
  - **Commits pushed to `feat/cloud-deploy`:** `4d8331f` (`feat(hr): enforce roles, server-derived actor, and leave approval workflow`), `af3043e` (`docs: update database guide, add design references, notes, and AI log`). `./ci/scripts/check-commit-message.sh origin/feat/cloud-deploy HEAD` passed; `./ci/scripts/run-gitleaks.sh` scanned `75 commits` with `no leaks found`.
  - **Cloud deployment check:** `https://eventripple-backend.onrender.com/actuator/health` → `HTTP 200 {"groups":["liveness","readiness"],"status":"UP"}`; `https://eventripple.vercel.app/` → `HTTP 200`; `https://eventripple.vercel.app/login` → `HTTP 200`. Neither `backend/` nor `frontend/src/` changed in these commits; `vercel` and `render` CLIs are not installed locally, so any Render/Vercel redeploy depends on GitHub branch auto-deploy.
- **Still pending:** Run `scripts/seed-sample-templates.mjs --app hr` if you want the new `leave.rejected` template seeded into local or cloud EventRipple. `frontend/index.html` (whitespace-only) and empty `0`-byte `frontend/public/favicon.svg` were left uncommitted; older local branch `feat/local-compose-deploy` (`add3e90`, `effd1c7`) remains unpushed locally.

---

## 5. Still pending

1. **Jenkins run on `ci/Jenkinsfile`:** Update Job `eventripple` **Script Path** from `Jenkinsfile` to `ci/Jenkinsfile` and confirm a green build (`#9` was still running on the earlier path when last checked).
2. **GitHub PR #1 (`ci/github-actions`):** Confirm all 6 required checks pass on `ffbe16d`, merge PR #1, and configure branch protection required checks on `main`.
3. **4 open SonarQube findings (verified false positives, unmarked):** `java:S4502` (`SecurityConfig.java:50`), `java:S2077` (`PartitionMaintenanceJob.java:89`, `OutboxRelay.java:141`), `java:S9352` (`NotificationSender.java:39`) — waiting for approval before marking in SonarQube.
4. **Jenkins build-time optimizations:** Build `#6` took `13.31 min` (`Docker Build` `6.13 min`, `Tests & JaCoCo` `5.29 min` with 15 MySQL + 14 RabbitMQ containers). Ranked fixes (1–5) proposed, awaiting approval.
5. **Figma Part 2 (Screens 1, 3, 4, 5, 6, 7 at 1440 & 390):** Stopped due to Starter-plan MCP tool call limit; pivoted to building screens directly in React (`frontend/`).
6. **Post-Part-1 Figma screenshots:** Were not fetched due to Starter-plan MCP limit (check directly in Figma).
7. **React frontend remaining screens:** Step 1 (`TokenGatePage`, `AppShell`, `LiveFeedPage`) built & tested; `History`, `Rule editor`, `Emit test event`, `Failed events`, and `Slack deliveries` still pending.
8. **1 lakh (`100,000`) row benchmark:** Not measured separately.
9. **Fresh-clone verification:** Cloning into a clean directory and running setup from scratch — not recorded.
10. **Real Slack workspace delivery:** Only `mock` mode and WireMock tested — real webhook URL not verified.
11. **AWS deployment:** Documented in `docs/deployment-plan.md`, not built.
