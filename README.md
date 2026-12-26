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
