# EventRipple

EventRipple is an activity feed aggregator. Source services send events to a single API, a worker turns each event into a readable feed item, people browse and filter the feed, and notable events can be forwarded to Slack.

This repository currently contains the backend skeleton (Spring Boot 4.2.1, Java 25, MySQL 8.4, RabbitMQ 4, Flyway, Actuator, and Testcontainers).

## Prerequisites

- Java 25 (Temurin)
- Docker with Docker Compose (for local services and Testcontainers integration tests)

## Environment setup

Copy `.env.example` to `.env` in the repository root and replace the placeholder credentials:

```bash
cp .env.example .env
```

All database and RabbitMQ hosts, ports, usernames, and passwords come from environment variables. The `dev` profile optionally imports `../.env` when run from `backend/`.

If any default host port (`SERVER_PORT`, `DB_PORT`, `RABBITMQ_PORT`, or `RABBITMQ_MANAGEMENT_PORT`) is already in use on your machine, change it in `.env`.

## Start

1. Start MySQL and RabbitMQ from the repository root:

   ```bash
   docker compose up -d --wait
   ```

2. Start the backend from `backend/` with the `dev` profile:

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

## Authentication tokens (dev)

All `/api/**` endpoints require an HS256 Bearer JWT signed with `JWT_SECRET` (at least 32 bytes, set in `.env` with no default). Only `/actuator/health/**` (and Swagger UI in `dev` only, with an **Authorize** button) are open without a token.

Generate local tokens for `admin`, `user`, `billing`, `crm`, and `support` (default expiry 24h; override with `JWT_TTL_SECONDS`):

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

## Check health

Only the `health` Actuator endpoint is exposed (with full details enabled in `dev` only). Using `SERVER_PORT` from your `.env` (default `8081` in `.env.example`):

```bash
curl -i http://localhost:${SERVER_PORT}/actuator/health
curl -i http://localhost:${SERVER_PORT}/actuator/health/readiness
```

`/actuator/health/readiness` depends only on the database (`readinessState` and `db`), not RabbitMQ; `/actuator/health` reports RabbitMQ as well.

## Test

Run the build and Testcontainers integration test from `backend/`:

```bash
cd backend
./mvnw clean verify
```

Docker must be running so Testcontainers can start `mysql:8.4.13.1` and `rabbitmq:4.4.2-management`.

## Stop

1. Stop the backend process with `Ctrl+C`.
2. Stop the Docker Compose services from the repository root (preserving volumes):

   ```bash
   docker compose down
   ```

## Sample producer apps (`billing`, `crm`, `support`)

`sample-producer/` is one Spring Boot codebase run three times on `127.0.0.1` (`8091`, `8092`, `8093`), each with its own MySQL schema, scoped DB user, transactional outbox, and service JWT.

### 1. Add sample passwords and tokens to `.env` (without printing secrets)

```bash
# Append DB passwords generated with openssl (silent — nothing printed to stdout)
printf 'BILLING_DB_PASSWORD=%s\nCRM_DB_PASSWORD=%s\nSUPPORT_DB_PASSWORD=%s\n' \
  "$(openssl rand -hex 16)" "$(openssl rand -hex 16)" "$(openssl rand -hex 16)" >> .env

# Mint 24h service tokens (JWT_TTL_SECONDS default is 86400) and append silently
(
  set -a; source .env; set +a
  printf 'BILLING_SERVICE_TOKEN=%s\nCRM_SERVICE_TOKEN=%s\nSUPPORT_SERVICE_TOKEN=%s\n' \
    "$(node scripts/mint-dev-token.mjs billing)" \
    "$(node scripts/mint-dev-token.mjs crm)" \
    "$(node scripts/mint-dev-token.mjs support)" >> .env
)
```

**Token lifetime & renewal:** `scripts/mint-dev-token.mjs` mints HS256 tokens valid for **24 hours** (`JWT_TTL_SECONDS=86400` by default). If a token expires, EventRipple returns `401`; the producer **keeps retrying indefinitely** at capped backoff (up to 60s) and logs a clear warning — no rows are marked `FAILED` or lost. To renew a token, re-mint it silently (e.g. replace `BILLING_SERVICE_TOKEN` in `.env` with a fresh `JWT_TTL_SECONDS=86400 node scripts/mint-dev-token.mjs billing`) and restart that producer instance; queued outbox rows deliver with their original stable `event_id` and deduplicate automatically.

### 2. Create the 3 MySQL schemas and scoped users (keeps existing volume)

```bash
(
  set -a; source .env; set +a
  ./scripts/create-sample-schemas.sh
)
```

### 3. Run all three sample apps (in separate terminals)

```bash
# Billing (port 8091)
(set -a; source .env; set +a; AGG_PORT="$SERVER_PORT"; cd sample-producer && \
  SERVER_PORT=8091 PRODUCER_SOURCE=billing DB_NAME=sample_billing DB_USER=billing_app \
  DB_PASSWORD="$BILLING_DB_PASSWORD" SERVICE_TOKEN="$BILLING_SERVICE_TOKEN" \
  AGGREGATOR_URL="http://127.0.0.1:${AGG_PORT}" ../backend/mvnw spring-boot:run)

# CRM (port 8092)
(set -a; source .env; set +a; AGG_PORT="$SERVER_PORT"; cd sample-producer && \
  SERVER_PORT=8092 PRODUCER_SOURCE=crm DB_NAME=sample_crm DB_USER=crm_app \
  DB_PASSWORD="$CRM_DB_PASSWORD" SERVICE_TOKEN="$CRM_SERVICE_TOKEN" \
  AGGREGATOR_URL="http://127.0.0.1:${AGG_PORT}" ../backend/mvnw spring-boot:run)

# Support (port 8093)
(set -a; source .env; set +a; AGG_PORT="$SERVER_PORT"; cd sample-producer && \
  SERVER_PORT=8093 PRODUCER_SOURCE=support DB_NAME=sample_support DB_USER=support_app \
  DB_PASSWORD="$SUPPORT_DB_PASSWORD" SERVICE_TOKEN="$SUPPORT_SERVICE_TOKEN" \
  AGGREGATOR_URL="http://127.0.0.1:${AGG_PORT}" ../backend/mvnw spring-boot:run)
```

### 4. Demo one event from each

```bash
curl -sS -X POST http://127.0.0.1:8091/api/records -H "Content-Type: application/json" \
  -d '{"type":"invoice.created","actor":"Asha","actorId":"u-1","subject":"INV-DEMO-1","data":{"amount":1200.50,"currency":"INR"}}'
curl -sS -X POST http://127.0.0.1:8092/api/records -H "Content-Type: application/json" \
  -d '{"type":"deal.won","actor":"Rohan","actorId":"u-2","subject":"DEAL-DEMO-1","data":{"amount":50000,"currency":"USD"}}'
curl -sS -X POST http://127.0.0.1:8093/api/records -H "Content-Type: application/json" \
  -d '{"type":"ticket.resolved","actor":"Neha","actorId":"u-3","subject":"TKT-DEMO-1","data":{"priority":"high"}}'
```

### 5. Test `sample-producer`

```bash
cd sample-producer
../backend/mvnw clean verify
```
