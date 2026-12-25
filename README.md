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

## Check health

Only the `health` Actuator endpoint is exposed (with full details enabled in `dev` only). Using `SERVER_PORT` from your `.env` (default `8081` in `.env.example`):

```bash
curl -i http://localhost:${SERVER_PORT}/actuator/health
```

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
