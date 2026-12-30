# EventRipple Deployment Plan

## Local full-stack Docker Compose (one command, isolated from dev)

Runs MySQL, RabbitMQ, two backend instances (`app1`, `app2`), Nginx serving the built React dashboard and proxying `/api/` + unbuffered SSE (`/api/feed/stream`) + rate-limited `/api/events`, and all three sample apps (`billing-app`, `crm-app`, `support-app`) built from the shared [sample-apps/Dockerfile](../sample-apps/Dockerfile). All published ports bind strictly to `127.0.0.1`.

### Prerequisites
Copy `.env.example` to `.env` and fill in passwords/secrets (never commit `.env`):
- `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD`, `JWT_SECRET` (≥ 32 bytes)
- `BILLING_DB_PASSWORD`, `CRM_DB_PASSWORD`, `SUPPORT_DB_PASSWORD` *(use URL/SQL-safe alphanumeric/hex values; [scripts/mysql-init/01-sample-schemas.sh](../scripts/mysql-init/01-sample-schemas.sh) creates the three sample schemas and scoped users on a fresh empty MySQL volume)*
- `BILLING_SERVICE_TOKEN`, `CRM_SERVICE_TOKEN`, `SUPPORT_SERVICE_TOKEN` *(mint with `node scripts/mint-dev-token.mjs <billing|crm|support>`)*
- `ADMIN_BOOTSTRAP_EMAIL`, `ADMIN_BOOTSTRAP_NAME`, `ADMIN_BOOTSTRAP_PASSWORD` *(optional, creates the first dashboard `ADMIN` account with no default password)*
- Override `DB_PORT`, `RABBITMQ_PORT`, `RABBITMQ_MANAGEMENT_PORT`, `NGINX_PORT`, `BILLING_PORT`, `CRM_PORT`, and `SUPPORT_PORT` in `.env` if your dev stack already occupies defaults.

### Start (separate project & volumes so dev data is untouched)
```bash
docker compose -p eventripple-stack --profile full up -d --build --wait
```

Access:
- Dashboard (React + Nginx proxy): `http://127.0.0.1:${NGINX_PORT:-8082}`
- Billing app: `http://127.0.0.1:${BILLING_PORT:-8091}`
- CRM app: `http://127.0.0.1:${CRM_PORT:-8092}`
- Support app: `http://127.0.0.1:${SUPPORT_PORT:-8093}`

Optional — seed the 6 sample-app feed templates (after `nginx` is healthy):
```bash
set -a && source .env && set +a
ADMIN_TOKEN="$(node scripts/mint-dev-token.mjs admin)" AGGREGATOR_URL="http://127.0.0.1:${NGINX_PORT:-8082}" node scripts/seed-sample-templates.mjs
```

### Verify SSE & health through Nginx
```bash
curl -fsS "http://127.0.0.1:${NGINX_PORT:-8082}/actuator/health"
curl -N "http://127.0.0.1:${NGINX_PORT:-8082}/api/feed/stream" -H "Authorization: Bearer ${USER_TOKEN}"
```

### Logs
```bash
docker compose -p eventripple-stack --profile full logs -f --tail=100
docker compose -p eventripple-stack --profile full logs -f app1 app2 nginx
```

### Stop (preserves volumes)
```bash
docker compose -p eventripple-stack --profile full down
```
*(Add `-v` only when intentionally wiping the isolated `eventripple-stack` volumes.)*

### Update
```bash
git pull
docker compose -p eventripple-stack --profile full up -d --build --wait
```

### Rollback
1. Check out the previous known-good commit or tag (`git checkout <prev-ref>`).
2. Rebuild and restart only the changed services (preserving MySQL and RabbitMQ volumes; keep Flyway migrations backward compatible):
   ```bash
   docker compose -p eventripple-stack --profile full up -d --build --wait
   ```
3. Verify `http://127.0.0.1:${NGINX_PORT:-8082}/actuator/health/readiness` returns `UP`.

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
