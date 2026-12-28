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
