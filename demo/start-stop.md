# EventRipple — Start & Stop Commands

Copy-paste commands to start, verify, and stop EventRipple locally.

> **Security note:** Never paste real passwords, JWT secrets, or tokens into docs or commits. All commands below read values from your local `.env` file.

---

## 1. Full Docker Compose demo stack (recommended)

Runs MySQL, RabbitMQ, two backend replicas (`app1`, `app2`), Nginx serving the built React dashboard, and all five sample apps (`billing-app`, `crm-app`, `support-app`, `mail-app`, `hr-app`) in an isolated Compose project **`eventripple-demo`** without touching dev data.

### Start (fast restart if images are already built)

```bash
cd /Users/mayur/eventripple
DB_PORT=3310 RABBITMQ_PORT=5674 RABBITMQ_MANAGEMENT_PORT=15674 \
NGINX_PORT=8088 BILLING_PORT=8091 CRM_PORT=8092 SUPPORT_PORT=8093 MAIL_PORT=8094 HR_PORT=8095 \
CORS_ALLOWED_ORIGINS=http://127.0.0.1:8088 \
docker compose -p eventripple-demo --env-file .env --profile full up -d --wait
```

### Start with fresh rebuild & fresh 7-day sample-app tokens

Use this after code edits or if sample-app events stay stuck on `"Waiting to send"` due to expired service tokens.

```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a
export JWT_TTL_SECONDS=604800
export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
export CRM_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs crm)"
export SUPPORT_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs support)"
export MAIL_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs mail)"
export HR_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs hr)"
DB_PORT=3310 RABBITMQ_PORT=5674 RABBITMQ_MANAGEMENT_PORT=15674 \
NGINX_PORT=8088 BILLING_PORT=8091 CRM_PORT=8092 SUPPORT_PORT=8093 MAIL_PORT=8094 HR_PORT=8095 \
CORS_ALLOWED_ORIGINS=http://127.0.0.1:8088 \
docker compose -p eventripple-demo --env-file .env --profile full up -d --build --wait
```

### Seed the 10 sample-app wording templates (once on a fresh DB)

```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a
ADMIN_TOKEN="$(node scripts/mint-dev-token.mjs admin)" \
AGGREGATOR_URL="http://127.0.0.1:8088" \
node scripts/seed-sample-templates.mjs
```

### Stop demo stack

```bash
# Stop containers (keep database & RabbitMQ data)
docker compose -p eventripple-demo --profile full down

# Stop containers AND wipe demo volumes (fresh empty DB next start)
docker compose -p eventripple-demo --profile full down -v
```

### URLs & ports (demo stack)

| Service | Port | URL |
| --- | --- | --- |
| Dashboard (Nginx + React + `/api` + SSE) | `8088` | http://127.0.0.1:8088 |
| Health check (via Nginx) | `8088` | http://127.0.0.1:8088/actuator/health |
| Billing desk (`billing-app`) | `8091` | http://127.0.0.1:8091 |
| Sales pipeline (`crm-app`) | `8092` | http://127.0.0.1:8092 |
| Help desk (`support-app`) | `8093` | http://127.0.0.1:8093 |
| Mailroom (`mail-app`) | `8094` | http://127.0.0.1:8094 |
| People & leave (`hr-app`) | `8095` | http://127.0.0.1:8095 |
| RabbitMQ Management | `15674` | http://127.0.0.1:15674 |
| MySQL (`eventripple-demo`) | `3310` | `127.0.0.1:3310` |
| RabbitMQ AMQP | `5674` | `127.0.0.1:5674` |

---

## 2. Local dev mode (separate terminals)

### Start infrastructure (MySQL `:3308`, RabbitMQ `:5672` / `:15672`)

```bash
cd /Users/mayur/eventripple
docker compose up -d --wait
```

### Start backend (`:8081`)

```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a
cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home \
  ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

### Start frontend (`:5173`)

```bash
cd /Users/mayur/eventripple/frontend
npm run dev
```

### Start sample apps (`:8091`–`:8095`)

Run each in its own terminal (replace `billing` / `BILLING` with `crm` / `CRM`, `support` / `SUPPORT`, `mail` / `MAIL`, or `hr` / `HR`):

```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a
export BILLING_AGGREGATOR_URL="http://127.0.0.1:${SERVER_PORT:-8081}"
export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
cd sample-apps && JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home \
  ./mvnw -pl billing-app -am spring-boot:run
```

### Stop local dev mode

1. Press `Ctrl+C` in each app terminal.
2. Stop Docker infrastructure:

```bash
cd /Users/mayur/eventripple
docker compose down
```

### URLs & ports (dev mode)

| Service | Port | URL |
| --- | --- | --- |
| Vite React Dashboard | `5173` | http://localhost:5173 |
| Backend API & Health | `8081` | http://localhost:8081/actuator/health |
| Swagger UI (`dev` profile only) | `8081` | http://localhost:8081/swagger-ui/index.html |
| Sample apps | `8091`–`8095` | http://127.0.0.1:8091 · http://127.0.0.1:8092 · http://127.0.0.1:8093 · http://127.0.0.1:8094 · http://127.0.0.1:8095 |
| RabbitMQ Management | `15672` | http://127.0.0.1:15672 |
| MySQL (dev) | `3308` | `127.0.0.1:3308` |

---

## 3. CI tools (Jenkins & SonarQube)

```bash
# Start (Jenkins :8085, SonarQube :9000)
cd /Users/mayur/eventripple
docker compose -f ci/docker-compose.ci.yml up -d --build --wait

# Stop (preserves volumes and history)
docker compose -f ci/docker-compose.ci.yml down
```

- **Jenkins:** http://127.0.0.1:8085/job/eventripple/
- **SonarQube:** http://127.0.0.1:9000/dashboard?id=eventripple-backend

---

## 4. Quick status & health checks

```bash
# List running EventRipple containers
docker ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'

# Check demo backend health through Nginx
curl -sS http://127.0.0.1:8088/actuator/health
```
