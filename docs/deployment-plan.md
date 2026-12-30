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

## Free-tier cloud deployment (Vercel + Render + Oracle Cloud MySQL + CloudAMQP)

This topology deploys the **React dashboard** on Vercel and the **Spring Boot backend** on Render (`prod` profile), backed by **Oracle Cloud Always Free MySQL HeatWave** and **CloudAMQP Little Lemur (Free)**. The three sample apps (`billing`, `crm`, `support`) are **not** hosted in the cloud; they run locally on your laptop and push events to the Render backend over HTTPS.

> **Why Oracle Cloud instead of Aiven:** Aiven retired its free MySQL tier (new free instances stopped in Nov 2026; existing free instances deleted 21 Dec 2026; cheapest paid MySQL plan is \$5/mo). Oracle Cloud Always Free MySQL HeatWave provides native MySQL 8.x with 50 GB storage, which supports `FOR UPDATE SKIP LOCKED`, `GET_LOCK`, and monthly `REORGANIZE PARTITION` unchanged.

### CloudAMQP broker compatibility (verified live)
Tested live against a free **CloudAMQP Little Lemur** instance (`RabbitMQ 4.4.1`, TLS on `amqps://`, non-default virtual host, verified via Management HTTP API) using the exact queue arguments declared by `RabbitConfig`:
- All 5 queues declared cleanly as `"type":"quorum"`: `dlq` and `dlq.parking` (`x-delivery-limit: -1`), `work` (`x-delivery-limit: 5`, `x-dead-letter-strategy: at-least-once`, `x-overflow: reject-publish`), plus `retry.1` and `dlq.retry` (`x-message-ttl`, `at-least-once`, `reject-publish`).
- `basic.nack(requeue=false)` (Spring's `default-requeue-rejected: false`) dead-lettered immediately to `dlq`.
- Simulated consumer crash (closing the channel without acking) incremented `x-delivery-count` (`null -> 1 -> 2 -> 3 -> 4 -> 5`) and dead-lettered to `dlq` on delivery 6.
- Temporary probe queues/exchanges were deleted after testing.

### Free-tier limits and caveats
| Service | Plan | Key limits & caveats |
| --- | --- | --- |
| **Render** | Free Web Service | `512 MB` RAM, ~0.1 shared CPU, **sleeps after 15 min idle** (~1 min cold start on next request), 750 free instance-hours/month, ephemeral filesystem. JVM flags in `backend/Dockerfile` (`MaxRAMPercentage=65.0`, `MaxMetaspaceSize=160m`, `Xss256k`) and HikariCP `max=5` keep memory within `512 MB`. |
| **Vercel** | Hobby (Free) | 100 GB/month Fast Data Transfer, SPA catch-all rewrite in `frontend/vercel.json`, 30-day deployment retention. |
| **CloudAMQP** | Little Lemur (Free) | Shared multi-tenant RabbitMQ `4.4.1` isolated by virtual host, max 100 queues, 10,000 queued messages, 2M messages/month. Requires TLS (`5671`) and your assigned virtual host. |
| **Oracle Cloud** | Always Free MySQL HeatWave | Native MySQL, 50 GB storage. Requires a credit card for signup verification. **Network caveat:** HeatWave DB systems sit inside a private VCN subnet by default; Render needs either a public endpoint or a tiny Always Free `VM.Standard.E2.1.Micro` relay/proxy exposing `3306` with TLS and strict security-list rules. |

> **SSE on Render Free:** `frontend/src/api/client.ts` connects `/api/feed/stream` directly to `VITE_API_BASE_URL` (the Render URL) using `fetch()` with the `Authorization: Bearer` header. `SSE_MAX_CONNECTIONS` is lowered to `50` in `prod` to protect the `512 MB` container. When Render sleeps after 15 min idle, active SSE streams drop and reconnect automatically once the service wakes up.

### Environment variables (Render backend)
`render.yaml` declares all variables with zero secret values (`sync: false` prompts you to enter values directly in the Render dashboard). Never commit secret values or paste them into logs/chat.

| Variable | Secret? | Default in `render.yaml` / `prod` | Notes |
| --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Non-secret | `prod` | Activates TLS, small Hikari pool, `show-details: never`, Swagger disabled. |
| `DB_HOST` | Non-secret | _(enter manually)_ | Oracle Cloud MySQL endpoint hostname (or proxy VM hostname). |
| `DB_PORT` | Non-secret | `3306` | MySQL TCP port. |
| `DB_NAME` | Non-secret | _(enter manually)_ | Database schema name (e.g. `eventripple`). |
| `DB_USER` | Non-secret | _(enter manually)_ | Application DB username. |
| `DB_PASSWORD` | **Secret** | _(enter manually)_ | Application DB password. |
| `DB_SSL_MODE` | Non-secret | `VERIFY_IDENTITY` | Strict MySQL TLS hostname + cert verification. |
| `DB_POOL_MAX_SIZE` | Non-secret | `5` | Sized for Render `512 MB`. |
| `DB_POOL_MIN_IDLE` | Non-secret | `1` | Keeps idle DB connections minimal. |
| `RABBITMQ_HOST` | Non-secret | _(enter manually)_ | CloudAMQP hostname (without `amqps://`). |
| `RABBITMQ_PORT` | Non-secret | `5671` | AMQPS TLS port. |
| `RABBITMQ_VIRTUAL_HOST` | **Secret** (instance-specific) | _(enter manually)_ | Your CloudAMQP virtual host (do not commit or share). |
| `RABBITMQ_USER` | Non-secret | _(enter manually)_ | CloudAMQP username. |
| `RABBITMQ_PASSWORD` | **Secret** | _(enter manually)_ | CloudAMQP password. |
| `RABBITMQ_SSL_ENABLED` | Non-secret | `true` | Forces AMQPS TLS. |
| `JWT_SECRET` | **Secret** | _(enter manually)_ | Random string, **at least 32 UTF-8 bytes**. |
| `JWT_TTL_SECONDS` | Non-secret | `3600` | Dashboard JWT lifetime (1 hour). |
| `AUTH_RATE_LIMIT_MAX` | Non-secret | `5` | Max failed auth attempts per window. |
| `AUTH_RATE_LIMIT_WINDOW_SECONDS` | Non-secret | `60` | Auth rate-limit sliding window. |
| `CORS_ALLOWED_ORIGINS` | Non-secret | _(enter manually)_ | **Exact** Vercel origin, e.g. `https://<app>.vercel.app` (no trailing slash, no wildcard). |
| `ADMIN_BOOTSTRAP_EMAIL` | Non-secret | _(enter manually)_ | First admin email created on startup if no admin exists. |
| `ADMIN_BOOTSTRAP_NAME` | Non-secret | `Admin` | Display name for the bootstrapped admin. |
| `ADMIN_BOOTSTRAP_PASSWORD` | **Secret** | _(enter manually)_ | 8–72 UTF-8 bytes; no default password. |
| `EVENTRIPPLE_NOTIFY_MODE` | Non-secret | `mock` | Keep `mock` unless a real Slack webhook is configured (`webhook`). |
| `SLACK_WEBHOOK_URL` | **Secret** | _(blank / optional)_ | Required only when `EVENTRIPPLE_NOTIFY_MODE=webhook`. |
| `SSE_MAX_CONNECTIONS` | Non-secret | `50` | Caps concurrent SSE streams on `512 MB`. |

### Environment variables (Vercel frontend)
| Variable | Secret? | Value | Notes |
| --- | --- | --- | --- |
| `VITE_API_BASE_URL` | Non-secret | `https://<render-service>.onrender.com` | Public backend URL (no trailing slash). Used for both REST API calls and direct `/api/feed/stream` SSE connections. |

### Step-by-step setup
1. **Oracle Cloud MySQL HeatWave:**
   - Provision an Always Free MySQL HeatWave DB system, create schema `eventripple` and an app user with privileges on `eventripple`.
   - Ensure the DB is reachable from Render over TLS on port `3306` (either via a public endpoint or an Always Free `VM.Standard.E2.1.Micro` proxy VM inside the VCN with TLS passthrough).
2. **CloudAMQP:**
   - Create a free **Little Lemur** instance (already verified compatible above). Note the host, port `5671`, virtual host, username, and password privately.
3. **Render (backend):**
   - Push the branch to GitHub (or merge when approved).
   - In Render, choose **New → Blueprint**, select this repo and branch, and review `render.yaml` (`rootDir: backend`, `dockerfilePath: ./Dockerfile`, `healthCheckPath: /actuator/health/readiness`).
   - Enter every `sync: false` environment variable from the table above (set `CORS_ALLOWED_ORIGINS` temporarily or update it right after step 4).
   - Deploy and wait for `/actuator/health/readiness` to report `UP`.
4. **Vercel (frontend):**
   - Import this repo in Vercel, set **Root Directory** to `frontend`, framework preset **Vite**, build command `npm run build`, output directory `dist`.
   - `frontend/vercel.json` handles SPA client-side routing (`"/((?!assets/).*)" -> "/index.html"`).
   - Add `VITE_API_BASE_URL=https://<your-render-service>.onrender.com` (no trailing slash) and deploy.
5. **Close the CORS loop:**
   - Copy the exact Vercel origin (`https://<your-app>.vercel.app`, no trailing slash) into Render's `CORS_ALLOWED_ORIGINS` and trigger a redeploy (or wait for Render to restart with the new value).

### Rollback (Render + Vercel)
- **Render:** Open the service → **Events / Deploys** → pick the previous healthy deploy → **Rollback to this deploy**. Because Flyway migrations are kept backward compatible (expand-then-contract), the prior image continues running safely against the current schema.
- **Vercel:** Open the project → **Deployments** → pick the previous working deployment → **Instant Rollback** (or **Promote to Production**).
- **Database:** Never run destructive down-migrations automatically; fix forward with a new migration or restore from Oracle Cloud backup if data corruption occurred.

### Connecting laptop sample apps to the cloud backend
Keep the three sample apps (`billing`, `crm`, `support`) on your laptop and point them at your Render HTTPS URL using a `SERVICE` JWT signed with the **same `JWT_SECRET`** configured on Render (never save that secret or token in the repo).

```bash
# 1) Set the cloud URL and secret ONLY in your current shell (do not commit or echo).
export AGGREGATOR_URL="https://<your-render-service>.onrender.com"
read -rs JWT_SECRET && export JWT_SECRET

# 2) Seed templates once on the cloud dashboard (requires an admin JWT from POST /api/auth/login).
read -rs ADMIN_TOKEN && export ADMIN_TOKEN
node scripts/seed-sample-templates.mjs

# 3) Mint per-source SERVICE tokens (e.g. 24h TTL; override JWT_TTL_SECONDS if desired).
export BILLING_AGGREGATOR_URL="$AGGREGATOR_URL"
export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
export CRM_AGGREGATOR_URL="$AGGREGATOR_URL"
export CRM_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs crm)"
export SUPPORT_AGGREGATOR_URL="$AGGREGATOR_URL"
export SUPPORT_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs support)"

# 4) Start each app locally against its local MySQL schema (8091/8092/8093).
java -jar sample-apps/billing-app/target/billing-app-0.0.1-SNAPSHOT.jar
java -jar sample-apps/crm-app/target/crm-app-0.0.1-SNAPSHOT.jar
java -jar sample-apps/support-app/target/support-app-0.0.1-SNAPSHOT.jar
```

If the Render free backend is asleep when you click an action in a local sample app, the record stays `PENDING` in the local outbox and delivers automatically with backoff once Render finishes waking up.

### Cloud verification checklist (to run after manual deploy)
1. `GET https://<render>/actuator/health` returns `{"status":"UP"}`.
2. Sign in on Vercel (`POST /api/auth/login`) as the bootstrapped admin and as a newly registered `USER`.
3. Send the same test event twice (same `id` and `source`) and confirm it appears **once** in the feed.
4. Keep the Vercel Live feed open, send a new event, and confirm the live SSE update arrives directly from Render without reloading.
5. After Render idles for 15+ minutes and sleeps, hit `/actuator/health` and the dashboard again to confirm cold-start recovery and DB/RabbitMQ reconnection.
