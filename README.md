# EventRipple

EventRipple is an activity feed aggregator. Source services send events to a single API, a worker turns each event into a readable feed item, people browse and filter the feed, and notable events can be forwarded to Slack.

This repository contains the Spring Boot backend (`backend/`, Java 25, Spring Boot 4.2.1, MySQL 8.4, RabbitMQ 4, Flyway `V1`–`V9`, SSE, JWT auth + security, Slack notifier, failed-event replay, Actuator, Testcontainers), the React dashboard (`frontend/`), multi-module sample producer apps (`sample-apps/`, Flyway `V1`–`V2`, session auth + CSRF), Playwright browser E2E tests (`frontend/e2e/`), local CI (`ci/`), and GitHub Actions (`.github/workflows/`).

## Prerequisites

- Java 25 (Temurin). Check your active JDK with `java -version`. If it is not 25, set `JAVA_HOME` in your shell before running `./mvnw`:

  ```bash
  export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home
  export PATH="$JAVA_HOME/bin:$PATH"
  ```

- Docker with Docker Compose (for local services and Testcontainers integration tests)
- Node.js `22.20+` and `npm` (for token minting, `frontend/`, Prisma Studio, and Playwright E2E)

## Environment setup

Copy `.env.example` to `.env` in the repository root and replace the placeholder credentials:

```bash
cp .env.example .env
```

All database and RabbitMQ hosts, ports, usernames, and passwords come from environment variables. The `dev` profile optionally imports `../.env` when run from `backend/`.

If any default host port (`SERVER_PORT`, `DB_PORT`, `RABBITMQ_PORT`, or `RABBITMQ_MANAGEMENT_PORT`) is already in use on your machine, change it in `.env`.

## Start

1. Check that port `8081` (or your `SERVER_PORT` in `.env`) is free:

   ```bash
   lsof -iTCP:8081 -sTCP:LISTEN -n -P
   ```

   If a process is listed, stop it or change `SERVER_PORT` in `.env`.

2. Start MySQL and RabbitMQ from the repository root:

   ```bash
   docker compose up -d --wait
   ```

3. Start the backend from `backend/` with the `dev` profile:

   ```bash
   cd backend
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
   ```

   In `dev`, Swagger UI is available at `http://localhost:${SERVER_PORT}/swagger-ui/index.html`.

## View the database (Prisma Studio)

Run Prisma Studio directly on your host (so its origin check matches your browser). From the repository root:

```bash
set -a; source .env; set +a
DB_URL=$(node -e 'console.log(`mysql://${encodeURIComponent(process.env.DB_USER)}:${encodeURIComponent(process.env.DB_PASSWORD)}@127.0.0.1:${process.env.DB_PORT}/${encodeURIComponent(process.env.DB_NAME)}`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port "${DB_VIEWER_PORT:-5556}"
```

Never run `prisma migrate` or `prisma db push`; Flyway owns the schema.

## Authentication & first admin

Dashboard users register and sign in with email and password (`POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me`). Passwords are hashed with BCrypt and must be **8 to 72 UTF-8 bytes**. Registration always creates a `USER` (member) account; roles stay `ADMIN` and `USER`. Issued HS256 JWTs expire after **1 hour** (`JWT_TTL_SECONDS=3600`). Repeated failed logins and registrations are rate limited with `429` + `Retry-After` (`AUTH_RATE_LIMIT_MAX=5`, `AUTH_RATE_LIMIT_WINDOW_SECONDS=60`).

> **Logout note:** Dashboard logout clears the browser tab's `sessionStorage` only and **does not revoke an issued JWT**. An already-issued token stays accepted by the API until its 1-hour `exp`.

### Create the first admin (no default password)

Set the three bootstrap environment variables when starting the backend (never commit a real password to `.env.example` or the repository):

```bash
ADMIN_BOOTSTRAP_EMAIL=admin@example.com \
ADMIN_BOOTSTRAP_NAME=Admin \
ADMIN_BOOTSTRAP_PASSWORD='replace-with-8-to-72-byte-password' \
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

If that email does not already exist in `app_user`, the startup runner creates the `ADMIN` account with a BCrypt hash. If `ADMIN_BOOTSTRAP_PASSWORD` is blank, bootstrap is skipped.

### Dev/service tokens

All `/api/**` endpoints except `POST /api/auth/register` and `POST /api/auth/login` require an HS256 Bearer JWT signed with `JWT_SECRET` (at least 32 bytes, set in `.env` with no default). Only `/actuator/health/**` (and Swagger UI in `dev` only, with an **Authorize** button) are open without a token.

Generate local `SERVICE` tokens for `billing`, `crm`, and `support` (or short-lived `admin`/`user` tokens for curl debugging; default expiry 24h, override with `JWT_TTL_SECONDS`):

```bash
set -a; source .env; set +a
node scripts/mint-dev-token.mjs           # prints all 5 tokens
ADMIN_TOKEN=$(node scripts/mint-dev-token.mjs admin)
BILLING_TOKEN=$(node scripts/mint-dev-token.mjs billing)
```

## Send a test event

```bash
curl -i -X POST "http://localhost:${SERVER_PORT}/api/events" \
  -H "Authorization: Bearer ${BILLING_TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "id": "evt-demo-1",
    "source": "billing",
    "type": "invoice.created",
    "occurredAt": "2026-12-25T15:30:00.123+05:30",
    "actor": "Asha",
    "actorId": "u-1",
    "subject": "INV-104",
    "data": { "amount": 12000.50, "currency": "INR" }
  }'
```

*(On a fresh database with no templates yet, events render with the fallback line `Asha · invoice.created · INV-104`. Run `ADMIN_TOKEN=... node scripts/seed-sample-templates.mjs` to create the sample-app templates first.)*

## Frontend (React + TypeScript + Vite)

The UI lives in `frontend/` and runs with Vite on `http://localhost:5173`. In development, Vite proxies `/api` requests to `http://127.0.0.1:8081` (override with `VITE_API_PROXY_TARGET`).

### 1. Start the frontend

Make sure the backend is already running (Step 3 of **Start** above), then:

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`.

### 2. Sign in or create an account

Open `http://localhost:5173/register` to create a member (`USER`) account, or sign in at `/login` with the first admin account created via `ADMIN_BOOTSTRAP_*`. Tokens are kept in `sessionStorage` for that browser tab only and sent strictly in the `Authorization` header. Logout clears `sessionStorage` and returns to `/login` (it does not revoke an issued token). Expired sessions return to `/login` with an expiry notice.

### 3. Send sample events so the Live feed shows data

Use a `billing` service token with `POST /api/events`, or an `admin` token with `POST /api/events/test` (note: `occurredAt` cannot be more than 5 minutes in the future):

```bash
set -a; source .env; set +a
ADMIN_TOKEN=$(node scripts/mint-dev-token.mjs admin)
NOW_UTC=$(date -u +"%Y-%m-%dT%H:%M:%S.000Z")

curl -i -X POST "http://localhost:${SERVER_PORT:-8081}/api/events/test" \
  -H "Authorization: Bearer ${ADMIN_TOKEN}" \
  -H "Content-Type: application/json" \
  -d "{
    \"id\": \"ui-demo-1\",
    \"source\": \"billing\",
    \"type\": \"payment.received\",
    \"occurredAt\": \"${NOW_UTC}\",
    \"actor\": \"Asha\",
    \"actorId\": \"u-1\",
    \"subject\": \"Acme\",
    \"data\": { \"amount\": 12000, \"currency\": \"INR\" }
  }"
```

### 4. Frontend checks

```bash
cd frontend
npm run typecheck
npm run test
npm run test:coverage   # enforces >= 90% lines, statements, branches, functions
npm run build
```

### 5. Browser E2E tests (Playwright, isolated `_e2e` databases)

The browser E2E suite (`frontend/e2e/`) covers all 8 specs:
- **`live-feed.spec.ts`:** creates a notable template, opens the Live feed, waits for SSE `Live`, sends an event, clicks **Show 1 new event**, and asserts the rendered sentence appears without a page reload.
- **`history-filters.spec.ts`:** tests `Person` (`actorId` and `actor`-only), `Source`, `Type`, `From`/`To` date range (via UI date inputs), and a combined filter, checking both shown and excluded rows.
- **`failed-events.spec.ts`:** member denied (`403` / no-permission panel); admin views reason and `attempts`, replays with inline confirmation, and verifies single feed row.
- **`slack-deliveries.spec.ts`:** member denied (`403` / no-permission panel); admin verifies `SENT` delivery and status filter.
- **`event-detail.spec.ts`:** member sees status only (no `data`, `failureReason`, or Slack `lastError`); admin sees raw JSON and Slack status.
- **`shortcuts.spec.ts`:** `j`/`k` row selection, `Enter` drawer open, `?` help dialog, `/` jump to History, `Escape` close.
- **`analytics.spec.ts`:** trailing 24-hour analytics strip grouped by source on Live feed.
- **`full-az.spec.ts`:** checks all 5 ports (`5173`, `8081`, `8091–8093`), tracks `console.error`/`pageerror`/unexpected HTTP errors, tests token gate negative cases, member restrictions, admin flows (rule create/delete, emit test event, mocked `500`), clicks both buttons on Billing, CRM, and Support verifying `SENT` + exact count `1` + `notable` flag + Support hides Amount/Currency, and captures `360px` & `1440px` screenshots under `frontend/test-results/screenshots/`.

A `globalSetup` safety guard checks `E2E_DB_NAME` (must be `eventripple_e2e`) and compares `/api/feed` and `/api/feed/facets` against `eventripple_e2e` in MySQL, aborting immediately if the backend points at the dev database. Runtime `ADMIN`/`USER` tokens are signed in memory from `JWT_SECRET` (never from saved tokens in `.env`).

**One-time database & grant setup** (requires `scripts/create-sample-schemas.sh` to have been run first so `billing_app`, `crm_app`, and `support_app` exist; set `MYSQL_CONTAINER` if your Compose project name is not `eventripple`):

```bash
set -a && source .env && set +a
MYSQL_CONTAINER="${E2E_MYSQL_CONTAINER:-eventripple-mysql-1}"
MYSQL_CONTAINER="$MYSQL_CONTAINER" ./scripts/create-sample-schemas.sh
docker exec -i -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" mysql -u root <<EOF
CREATE DATABASE IF NOT EXISTS eventripple_e2e CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_billing_e2e CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_crm_e2e CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_support_e2e CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
GRANT ALL PRIVILEGES ON eventripple_e2e.* TO \`${DB_USER}\`@\`%\`;
GRANT ALL PRIVILEGES ON sample_billing_e2e.* TO 'billing_app'@'%';
GRANT ALL PRIVILEGES ON sample_crm_e2e.* TO 'crm_app'@'%';
GRANT ALL PRIVILEGES ON sample_support_e2e.* TO 'support_app'@'%';
FLUSH PRIVILEGES;
EOF
```

**Run the suite:**

1. Stop any running dev backend and dev sample apps first (so two backends do not consume the same RabbitMQ queues). Start the backend against `eventripple_e2e` with mock Slack:
   ```bash
   set -a && source .env && set +a
   cd backend
   DB_NAME=eventripple_e2e EVENTRIPPLE_NOTIFY_MODE=mock \
     JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home \
     ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
   ```
2. Seed the 6 sample-app templates into `eventripple_e2e` (required for `full-az.spec.ts`):
   ```bash
   (
     set -a && source .env && set +a
     ADMIN_TOKEN="$(node scripts/mint-dev-token.mjs admin)"
     export ADMIN_TOKEN
     AGGREGATOR_URL="http://127.0.0.1:${SERVER_PORT:-8081}" node scripts/seed-sample-templates.mjs
   )
   ```
3. Start all 3 sample apps against their `_e2e` databases (in separate terminals):
   ```bash
   (set -a && source .env && set +a; export BILLING_DB_NAME=sample_billing_e2e BILLING_AGGREGATOR_URL="http://127.0.0.1:${SERVER_PORT:-8081}" BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"; cd sample-apps && ./mvnw -pl billing-app spring-boot:run)
   (set -a && source .env && set +a; export CRM_DB_NAME=sample_crm_e2e CRM_AGGREGATOR_URL="http://127.0.0.1:${SERVER_PORT:-8081}" CRM_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs crm)"; cd sample-apps && ./mvnw -pl crm-app spring-boot:run)
   (set -a && source .env && set +a; export SUPPORT_DB_NAME=sample_support_e2e SUPPORT_AGGREGATOR_URL="http://127.0.0.1:${SERVER_PORT:-8081}" SUPPORT_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs support)"; cd sample-apps && ./mvnw -pl support-app spring-boot:run)
   ```
4. In another terminal, install Playwright's Chromium binary once if needed (`cd frontend && npx playwright install chromium`), then run Playwright (reuses Vite on `http://localhost:5173`, or starts it if stopped):
   ```bash
   cd frontend
   npm run test:e2e
   ```
   *(For an isolated Compose project or non-default ports, pass `E2E_MYSQL_CONTAINER`, `E2E_BACKEND_URL`, `E2E_BASE_URL`, `E2E_BILLING_URL`, `E2E_CRM_URL`, `E2E_SUPPORT_URL`, and start Vite with `FRONTEND_PORT=<port> VITE_API_PROXY_TARGET=<backend-url> npm run dev`.)*
5. When finished, stop the E2E processes and restart your normal dev backend and sample apps. Test rows remain inside the `_e2e` databases only.

## Check health

Only the `health` Actuator endpoint is exposed (with full details enabled in `dev` only). Using `SERVER_PORT` from your `.env` (default `8081` in `.env.example`):

```bash
curl -i http://localhost:${SERVER_PORT}/actuator/health
curl -i http://localhost:${SERVER_PORT}/actuator/health/readiness
```

`/actuator/health/readiness` depends only on the database (`readinessState` and `db`), not RabbitMQ; `/actuator/health` reports RabbitMQ as well.

## Test

Run the build, Maven Enforcer, Testcontainers integration tests, ArchUnit layer rules, and JaCoCo coverage gates (≥ 95% line, ≥ 90% branch) from `backend/`:

```bash
cd backend
./mvnw clean verify
```

Run PIT mutation testing on services (≥ 85% threshold):

```bash
cd backend
./mvnw org.pitest:pitest-maven:mutationCoverage
```

Docker must be running so Testcontainers can start `mysql:8.4.13.1` and `rabbitmq:4.4.2-management`.

## CI (14 Checks: Jenkins, SonarQube, GitHub Actions)

All CI configuration and shared check scripts live under `ci/`. See [ci/README.md](ci/README.md) for local commands, report URLs, and how to fix each failure.

- **Total unique checks:** **14**
  - **12** run in local Jenkins ([ci/Jenkinsfile](ci/Jenkinsfile))
  - **6** run as GitHub Actions workflows (`.github/workflows/` — required at repo root by GitHub)
  - **13** shared shell scripts live in `ci/scripts/` (PR title uses a GitHub Action directly)

| # | Check | What it verifies | Pass condition | Runs in | Script / file |
|---:|---|---|---|---|---|
| 1 | **PR title** | Conventional Commits PR title (`feat`, `fix`, `refactor`, `test`, `docs`, `chore`, `build`, `ci`, `perf`) | Matches allowed prefix + subject | GitHub PR | `.github/workflows/pr-title.yml` |
| 2 | **Commit message** | Conventional Commits subject (`HEAD` on Jenkins; all non-merge commits in PR on GitHub) | Regex match on every checked commit | Jenkins, GitHub PR | `ci/scripts/check-commit-message.sh`, `.github/workflows/commit-message.yml` |
| 3 | **Flyway unchanged** | SHA-256 of all 9 existing migration files vs `ci/flyway-checksums.sha256` | All 9 files `OK` | Jenkins | `ci/scripts/check-flyway.sh` |
| 4 | **Secret scan (Gitleaks)** | Full Git history secret scan (`ghcr.io/gitleaks/gitleaks:v8.30.1 --redact`) | Exit `0`, `no leaks found` | Jenkins, GitHub PR & `main` | `ci/scripts/run-gitleaks.sh`, `.github/workflows/secret-scan.yml` |
| 5 | **Version / Maven Enforcer** | Java `[25,26)`, Maven `[3.9,)`, and dependency convergence (`maven-enforcer-plugin:3.7.0`) | All rules pass on `backend` & `sample-apps` | Jenkins (explicit), GitHub (via `clean verify`) | `ci/scripts/check-versions.sh` |
| 6 | **Backend tests & JaCoCo** | Enforcer, unit + Testcontainers integration tests, ArchUnit, JaCoCo (`0.8.16`) | `BUILD SUCCESS`, **line ≥ 95%**, **branch ≥ 90%** | Jenkins, GitHub PR & `main` | `ci/scripts/run-backend-tests.sh`, `.github/workflows/backend-tests-coverage.yml` |
| 7 | **Sample apps tests** | Enforcer, unit + integration tests, and ArchUnit across `producer-core`, `billing`, `crm`, `support`, `mail`, `hr` | `BUILD SUCCESS` (7/7 modules) | Jenkins, GitHub PR & `main` | `ci/scripts/run-sample-apps-tests.sh`, `.github/workflows/sample-apps-tests.yml` |
| 8 | **Frontend checks** | `npm ci`, `typecheck`, `test:coverage` (≥ 90% all 4 metrics), and Vite build inside `node:22.20.0-bookworm-slim` (E2E is manual) | Exit `0` across all 4 steps | Jenkins | `ci/scripts/run-frontend-checks.sh` |
| 9 | **PIT mutation tests** | Bytecode mutation testing on backend service classes (`pitest-maven:1.31.1`) | Mutation score **≥ 85%** | Jenkins | `ci/scripts/run-pit.sh` |
| 10 | **SonarQube & Quality Gate** | Static analysis + JaCoCo XML import (`sonarqube:26.12.0.136340-community`) | Analysis `SUCCESS` & Quality Gate `OK` | Jenkins (local only) | `ci/scripts/run-sonar.sh` |
| 11 | **Docker build** | Builds `backend/Dockerfile` (pinned Temurin `25.0.2`, Ubuntu `24.04`, `apt-get upgrade`, non-root) | `docker build` exits `0` | Jenkins | `ci/scripts/run-docker-build.sh` |
| 12 | **Trivy image scan** | Scans built image OS + `app.jar` for `HIGH`/`CRITICAL` CVEs (`aquasec/trivy:0.77.0`, no ignore list) | Exit `0` (`0 HIGH`, `0 CRITICAL`) | Jenkins | `ci/scripts/run-trivy-image.sh` |
| 13 | **Isolated smoke test** | Ephemeral network + MySQL `8.4.13.1` + RabbitMQ `4.4.2-management` + app (no dev data/ports) | `/actuator/health` & `/readiness` = `UP` | Jenkins | `ci/scripts/run-smoke-test.sh` |
| 14 | **Actionlint** | Lints all `.github/workflows/*.yml` files (`rhysd/actionlint:1.7.12`) | Exit `0` (0 errors/warnings) | GitHub PR | `ci/scripts/run-actionlint.sh`, `.github/workflows/actionlint.yml` |

**Where to view reports:**
- **SonarQube:** http://127.0.0.1:9000/dashboard?id=eventripple-backend (issues: `/project/issues?id=eventripple-backend&resolved=false`)
- **PIT Mutation Report:** http://127.0.0.1:8085/job/eventripple/lastSuccessfulBuild/artifact/backend/target/pit-reports/index.html
- **JaCoCo Coverage Report:** http://127.0.0.1:8085/job/eventripple/lastSuccessfulBuild/artifact/backend/target/site/jacoco/index.html (GitHub: run **Summary → Artifacts → `backend-jacoco-report`**)
- **Jenkins Pipeline / Logs:** http://127.0.0.1:8085/job/eventripple/
- **GitHub Actions:** https://github.com/Mayur-k-s/eventripple/actions

```bash
# Start local SonarQube (http://127.0.0.1:9000) and Jenkins (http://127.0.0.1:8085)
docker compose -f ci/docker-compose.ci.yml up -d --build --wait

# Stop (preserves existing volumes and data)
docker compose -f ci/docker-compose.ci.yml down
```

In Jenkins, set the `eventripple` job's **Script Path** to `ci/Jenkinsfile`.

## Multi-instance stack (Nginx + 2 app instances)

Run two backend instances behind Nginx (with SSE buffering disabled on `/api/feed/stream` and rate limiting on `/api/events`):

```bash
docker compose --profile full up -d --build
```

See [docs/deployment-plan.md](docs/deployment-plan.md) for the AWS deployment, migration, rolling update, and rollback plan.

## Stop

1. Stop the backend process with `Ctrl+C`.
2. Stop the Docker Compose services from the repository root (preserving volumes):

   ```bash
   docker compose down
   ```

## Sample apps (`billing`, `crm`, `support`)

`sample-apps/` is a Maven multi-module project containing `producer-core` (shared transactional outbox, record API, aggregator client, and Flyway `V1__create_producer_tables.sql`) plus three thin Spring Boot apps (`billing-app`, `crm-app`, `support-app`) running on `127.0.0.1` (`8091`, `8092`, `8093`). Each app ignores the backend's `SERVER_PORT`, `DB_NAME`, `DB_USER`, and `DB_PASSWORD` from `.env` and uses app-specific environment variables (`BILLING_*`, `CRM_*`, `SUPPORT_*`).

### 1. Set sample passwords and tokens in `.env` (without printing secrets)

`.env.example` already includes placeholder entries for `BILLING_DB_PASSWORD`, `CRM_DB_PASSWORD`, `SUPPORT_DB_PASSWORD`, and `*_SERVICE_TOKEN`. **Replace** those placeholder values in `.env` (do not append duplicate lines):

```bash
# Generate 3 DB passwords silently with openssl (paste/substitute into .env)
openssl rand -hex 16
openssl rand -hex 16
openssl rand -hex 16

# Mint 24h service tokens (JWT_TTL_SECONDS default is 86400) after setting JWT_SECRET
(
  set -a; source .env; set +a
  node scripts/mint-dev-token.mjs billing
  node scripts/mint-dev-token.mjs crm
  node scripts/mint-dev-token.mjs support
)
```

*(For automated setups or CI, update those keys in place rather than printing tokens to shared logs.)*

**Token lifetime & renewal:** `scripts/mint-dev-token.mjs` mints HS256 tokens valid for **24 hours** (`JWT_TTL_SECONDS=86400` by default). If a token expires, EventRipple returns `401`; the producer **keeps retrying indefinitely** at capped backoff (up to 60s) and logs a clear warning — no rows are marked `FAILED` or lost. To renew a token, re-mint it silently (e.g. replace `BILLING_SERVICE_TOKEN` in `.env` with a fresh `JWT_TTL_SECONDS=86400 node scripts/mint-dev-token.mjs billing`) and restart that producer instance; queued outbox rows deliver with their original stable `event_id` and deduplicate automatically.

### 2. Create the 3 MySQL schemas and scoped users (keeps existing volume)

*(If your Compose project name is not `eventripple`, set `MYSQL_CONTAINER=<project>-mysql-1`.)*

```bash
(
  set -a; source .env; set +a
  MYSQL_CONTAINER="${MYSQL_CONTAINER:-eventripple-mysql-1}" ./scripts/create-sample-schemas.sh
)
```

### 3. Run all three sample apps (in separate terminals)

Each app reads its own env vars (`BILLING_SERVER_PORT`/`BILLING_DB_NAME`/`BILLING_DB_USER`/`BILLING_DB_PASSWORD`/`BILLING_SERVICE_TOKEN`, etc.) with defaults matching its port, schema, and DB user, so sourcing `.env` directly works without overriding backend variables:

```bash
# Billing (port 8091)
(set -a; source .env; set +a; cd sample-apps && ./mvnw -pl billing-app spring-boot:run)

# CRM (port 8092)
(set -a; source .env; set +a; cd sample-apps && ./mvnw -pl crm-app spring-boot:run)

# Support (port 8093)
(set -a; source .env; set +a; cd sample-apps && ./mvnw -pl support-app spring-boot:run)
```

### 4. Sample app authentication (sessions & CSRF)

Each sample app (`billing`, `crm`, `support`) keeps its own `producer_user` table (`V2__create_producer_user.sql`) and serves register, login, and logout views from `producer-core`'s shared static page. Sessions use `HttpOnly`, `SameSite=Strict` cookies with app-specific names (`ER_BILLING_SESSION`, `ER_CRM_SESSION`, `ER_SUPPORT_SESSION`) so cookies do not collide across `127.0.0.1` ports. State-changing `POST` endpoints require a matching `X-XSRF-TOKEN` header from `GET /api/auth/csrf` (`XSRF-BILLING`, `XSRF-CRM`, `XSRF-SUPPORT`). Every `/api/records` and `/api/outbox` call requires login (`401` when logged out, `403` without CSRF), and blank `actor` defaults to the signed-in user's `displayName`. The background `ProducerOutboxSender` continues authenticating to EventRipple with its `*_SERVICE_TOKEN`.

### 5. Demo one event from each (after signing in via the app UI or with session cookies + CSRF)

```bash
# Example using a cookie jar + CSRF token for billing (repeat on 8092/8093 for crm/support)
CSRF=$(curl -sS -c /tmp/billing.cookies http://127.0.0.1:8091/api/auth/csrf | node -e "const d = JSON.parse(require('fs').readFileSync(0,'utf8')); console.log(d.token);")
curl -sS -b /tmp/billing.cookies -c /tmp/billing.cookies -X POST http://127.0.0.1:8091/api/auth/register \
  -H "Content-Type: application/json" -H "X-XSRF-TOKEN: ${CSRF}" \
  -d '{"email":"demo@example.com","displayName":"Asha","password":"DemoPassword123!"}'
curl -sS -b /tmp/billing.cookies -X POST http://127.0.0.1:8091/api/records \
  -H "Content-Type: application/json" -H "X-XSRF-TOKEN: ${CSRF}" \
  -d '{"type":"invoice.created","subject":"INV-DEMO-1","data":{"amount":1200.50,"currency":"INR"}}'
```

### 5. Test `sample-apps`

```bash
cd sample-apps
./mvnw clean verify
```

### 6. How to add a fourth sample app (e.g., `warehouse-app`)

1. Create `sample-apps/warehouse-app/pom.xml` with parent `com.eventripple:sample-apps`, dependency `com.eventripple:producer-core`, `spring-boot-starter-test` (`test` scope), and `spring-boot-maven-plugin`.
2. Add `<module>warehouse-app</module>` to `sample-apps/pom.xml`.
3. Add `sample-apps/warehouse-app/src/main/java/com/eventripple/warehouse/WarehouseApplication.java`:
   - Annotate with `@SpringBootApplication(scanBasePackages = {"com.eventripple.warehouse", "com.eventripple.producer"})`, `@EntityScan(basePackages = "com.eventripple.producer")`, and `@EnableJpaRepositories(basePackages = "com.eventripple.producer")`.
   - Call `ProducerApplicationRunner.run(WarehouseApplication.class, "WAREHOUSE", 8094, args);` from `main` so backend `SERVER_PORT` in `.env` cannot override the app's port.
4. Add `sample-apps/warehouse-app/src/main/resources/application.yml` importing `classpath:producer-defaults.yml` and using `WAREHOUSE_*` env vars (`WAREHOUSE_SERVER_PORT:8094`, `WAREHOUSE_DB_NAME:sample_warehouse`, `WAREHOUSE_DB_USER:warehouse_app`, `WAREHOUSE_DB_PASSWORD`, `WAREHOUSE_SERVICE_TOKEN`, `producer.source: warehouse`).
5. Create the schema/user (`sample_warehouse` / `warehouse_app`), add `WAREHOUSE_DB_PASSWORD` and a `warehouse`-subject JWT (`WAREHOUSE_SERVICE_TOKEN`) to `.env`, and add a `WarehouseApplicationConfigTest` verifying it ignores backend `.env` vars.

## Cloud deployment (Vercel + Render + Filess.io MySQL + CloudAMQP)

The dashboard and backend run on free tiers (sample apps stay local on your laptop):

- **Dashboard (Vercel):** `https://eventripple.vercel.app` (`Root Directory: frontend`, `frontend/vercel.json` handles SPA routes)
- **Backend API & SSE (Render):** `https://eventripple-backend.onrender.com` (`render.yaml`, `prod` profile, `512 MB` RAM, sleeps after 15 min idle)
- **Database:** Filess.io MySQL `8.4.13-13` (TLS `VERIFY_IDENTITY`, `DB_POOL_MAX_SIZE=4` for `max_user_connections=5`, `10 MB` storage)
- **Broker:** CloudAMQP Little Lemur RabbitMQ `4.4.1` (TLS `5671`, quorum queues, DLQ)

See [docs/deployment-plan.md](docs/deployment-plan.md) for the full environment variable table (Secret vs Non-secret), limits, database compatibility probes, and rollback steps.

### How local sample apps update the cloud dashboard live

Your laptop only makes **outbound HTTPS** calls — no public URL or open port is needed on your laptop:

```text
Your browser (http://127.0.0.1:8091 / 8092 / 8093)
   │  action + session cookie + CSRF
   ▼
Local sample app (laptop)
   │  1) saves business row + outbox row in ONE transaction (local MySQL)
   │  2) background sender POSTs event over HTTPS with its SERVICE JWT
   ▼
Render backend (https://eventripple-backend.onrender.com)
   │  3) saves activity_event + outbox row (Filess.io MySQL, TLS)
   │  4) outbox relay publishes to CloudAMQP RabbitMQ (TLS 5671)
   │  5) consumer renders template → feed_item + publishes to SSE fanout exchange
   ▼
Your browser (https://eventripple.vercel.app)
   └─ holds an open SSE stream directly to Render (/api/feed/stream),
      so the new row appears live without refreshing!
```

- **Browser never holds the service token:** only the local sample-app backend holds its `SERVICE` JWT (scoped to its own `source`).
- **Survives Render sleeping:** if Render is asleep after 15 min idle, the sample-app action still succeeds immediately, stays `PENDING` in the local outbox, and retries with backoff until Render wakes up — delivering each event once (deduplicated by `(source, external_id)`).

### Connect local sample apps to the cloud backend

1. **Seed the 6 templates once** on the cloud DB (zsh-safe; run from repo root, never paste secrets into chat or git):

   ```bash
   export AGGREGATOR_URL="https://eventripple-backend.onrender.com"
   read -r "ADMIN_EMAIL?Admin email: " && export ADMIN_EMAIL
   read -r -s "ADMIN_PASSWORD?Admin password: " && echo && export ADMIN_PASSWORD
   ADMIN_TOKEN="$(python3 -c '
   import json, os, urllib.request
   req = urllib.request.Request(
       os.environ["AGGREGATOR_URL"] + "/api/auth/login",
       data=json.dumps({"email": os.environ["ADMIN_EMAIL"], "password": os.environ["ADMIN_PASSWORD"]}).encode(),
       headers={"Content-Type": "application/json"},
   )
   with urllib.request.urlopen(req) as r:
       print(json.load(r)["accessToken"])
   ')"
   export ADMIN_TOKEN
   node scripts/seed-sample-templates.mjs
   unset ADMIN_PASSWORD
   ```

2. **Mint per-source `SERVICE` tokens** using your **Render `JWT_SECRET`** and start all 3 apps pointing at Render (stop any local instances on `8091–8093` first):

   ```bash
   set -a && . .env && set +a
   export AGGREGATOR_URL="https://eventripple-backend.onrender.com"
   read -r -s "JWT_SECRET?Paste Render JWT_SECRET then Enter: " && echo && export JWT_SECRET

   export BILLING_AGGREGATOR_URL="$AGGREGATOR_URL"
   export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
   export CRM_AGGREGATOR_URL="$AGGREGATOR_URL"
   export CRM_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs crm)"
   export SUPPORT_AGGREGATOR_URL="$AGGREGATOR_URL"
   export SUPPORT_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs support)"

   java -jar sample-apps/billing-app/target/billing-app-0.0.1-SNAPSHOT.jar > /tmp/er-billing-cloud.log 2>&1 &
   java -jar sample-apps/crm-app/target/crm-app-0.0.1-SNAPSHOT.jar > /tmp/er-crm-cloud.log 2>&1 &
   java -jar sample-apps/support-app/target/support-app-0.0.1-SNAPSHOT.jar > /tmp/er-support-cloud.log 2>&1 &
   ```

3. Open `https://eventripple.vercel.app` (Live feed), trigger actions on `http://127.0.0.1:8091`, `8092`, or `8093`, and confirm each row moves from `PENDING` to `SENT` and appears live in the cloud dashboard.

Stop those three background apps anytime with:

```bash
pkill -f "billing-app-0.0.1-SNAPSHOT.jar|crm-app-0.0.1-SNAPSHOT.jar|support-app-0.0.1-SNAPSHOT.jar"
```
