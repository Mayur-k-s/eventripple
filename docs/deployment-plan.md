# EventRipple Deployment Plan

## Local multi-instance stack
Run two backend instances (`app1`, `app2`) behind Nginx (with SSE buffering disabled on `/api/feed/stream` and a 100 req/s rate limit on `/api/events`) without affecting existing MySQL/RabbitMQ volumes:

```bash
docker compose --profile full up -d --build
```

Verify through Nginx (`NGINX_PORT`, default `8082`):

```bash
curl -sS http://127.0.0.1:8082/actuator/health
curl -N http://127.0.0.1:8082/api/feed/stream -H "Authorization: Bearer ${USER_TOKEN}"
```

## Target AWS architecture
- **Frontend (planned):** S3 + CloudFront.
- **Ingress:** Application Load Balancer (TLS termination, idle timeout ≥ 3600s for SSE, target group health check `/actuator/health/readiness`).
- **Compute:** Amazon ECS Fargate running the `backend/Dockerfile` image (non-root user, Java 25 JRE). Start with 2 tasks across 2 AZs.
- **Database:** Amazon RDS for MySQL 8.4 Multi-AZ with automated backups and performance insights.
- **Messaging:** Amazon MQ for RabbitMQ 4 (quorum queues with `x-delivery-limit: 5`, DLQ with `x-delivery-limit: -1`).
- **Secrets:** AWS Secrets Manager injected as environment variables (`DB_PASSWORD`, `RABBITMQ_PASSWORD`, `JWT_SECRET`, `SLACK_WEBHOOK_URL`). Never baked into images or committed.
- **Registry & Observability:** Amazon ECR for images; CloudWatch Logs (structured logs with MDC `eventId`) and Micrometer metrics (`/actuator/metrics/**`, ADMIN only).

## Profiles and TLS
- `dev`: imports optional `../.env`, enables Swagger UI and detailed health, allows `useSSL=false` for local Docker MySQL.
- `staging` / `prod`: strict TLS to MySQL (no `useSSL=false`), Swagger UI disabled, health details hidden, all credentials strictly from environment variables with zero defaults.

## Migrations, rolling deploys, and rollback
1. Keep Flyway migrations **backward compatible** (expand-then-contract: add nullable columns or new tables first; remove old ones only in a later release).
2. ECS performs a rolling deployment: new tasks boot, pass `/actuator/health/readiness` (DB-only, so transient RabbitMQ blips do not yank healthy API tasks), join the ALB, and old tasks drain.
3. **Rollback:** shift ECS service back to the previous task definition revision; because migrations are backward compatible, the older binary continues running safely.
4. **Never** run destructive schema edits automatically on startup.

## Scaling triggers
1. Increase ECS task count (safe with `FOR UPDATE SKIP LOCKED` relay/sender and RabbitMQ fanout SSE).
2. Split worker/relay listeners into a dedicated task definition if CPU or queue depth rises.
3. Scale RDS instance class; add a **read replica** only when history queries saturate the primary after indexing/partition pruning are verified with `EXPLAIN ANALYZE`.
4. Archive old monthly `feed_item` partitions when retention policy requires it.
