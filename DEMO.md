# EventRipple — Demo Guide

A single reference sheet for running, presenting, and verifying **EventRipple** end-to-end: apps, ports, cloud URLs, database viewers, test/coverage/security reports, and all 14 CI checks.

> **Security note:** No passwords, JWT secrets, or tokens are written here. Use the values stored locally in your `.env` file (`ADMIN_BOOTSTRAP_EMAIL`, `ADMIN_BOOTSTRAP_PASSWORD`, `DEMO_USER_EMAIL`, `DEMO_USER_PASSWORD`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD`).

---

## 1. Start and stop locally

### Option A — Full Docker Compose stack (recommended for demos)

Runs MySQL, RabbitMQ, two backend replicas (`app1`, `app2`), Nginx serving the built React dashboard, and all three sample apps (`billing-app`, `crm-app`, `support-app`) in an isolated project **`eventripple-demo`** without touching dev data.

**Start (fast restart if already built):**
```bash
cd /Users/mayur/eventripple
DB_PORT=3310 RABBITMQ_PORT=5674 RABBITMQ_MANAGEMENT_PORT=15674 \
NGINX_PORT=8088 BILLING_PORT=8091 CRM_PORT=8092 SUPPORT_PORT=8093 \
CORS_ALLOWED_ORIGINS=http://127.0.0.1:8088 \
docker compose -p eventripple-demo --env-file .env --profile full up -d --wait
```

**Start with fresh rebuild and fresh 7-day sample-app service tokens** *(use after code edits or if service tokens expire)*:
```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a
export JWT_TTL_SECONDS=604800
export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
export CRM_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs crm)"
export SUPPORT_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs support)"
DB_PORT=3310 RABBITMQ_PORT=5674 RABBITMQ_MANAGEMENT_PORT=15674 \
NGINX_PORT=8088 BILLING_PORT=8091 CRM_PORT=8092 SUPPORT_PORT=8093 \
CORS_ALLOWED_ORIGINS=http://127.0.0.1:8088 \
docker compose -p eventripple-demo --env-file .env --profile full up -d --build --wait
```

**Seed the 6 sample-app templates (run once on a fresh DB):**
```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a
ADMIN_TOKEN="$(node scripts/mint-dev-token.mjs admin)" \
AGGREGATOR_URL="http://127.0.0.1:8088" \
node scripts/seed-sample-templates.mjs
```

**Stop (keep data):**
```bash
docker compose -p eventripple-demo --profile full down
```

**Stop and wipe demo volumes (fresh empty DB):**
```bash
docker compose -p eventripple-demo --profile full down -v
```

### Option B — Local dev mode (separate terminals)

Start infrastructure first:
```bash
cd /Users/mayur/eventripple
docker compose up -d --wait
```

Then run each app in its own terminal (backend `:8081`, Vite `:5173`, sample apps `:8091–8093` with `-am`):
```bash
# Backend
set -a && source .env && set +a
cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# Frontend
cd frontend && npm run dev

# Sample apps (use billing-app / crm-app / support-app with matching BILLING_/CRM_/SUPPORT_ env vars)
set -a && source .env && set +a
export BILLING_AGGREGATOR_URL="http://127.0.0.1:${SERVER_PORT:-8081}"
export BILLING_SERVICE_TOKEN="$(node scripts/mint-dev-token.mjs billing)"
cd sample-apps && JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./mvnw -pl billing-app -am spring-boot:run
```

Stop dev servers with `Ctrl+C`, then stop infra:
```bash
docker compose down
```

### Start and stop CI tools (Jenkins + SonarQube)

```bash
# Start (SonarQube on :9000, Jenkins on :8085)
docker compose -f ci/docker-compose.ci.yml up -d --build --wait

# Stop (preserves volumes and history)
docker compose -f ci/docker-compose.ci.yml down
```

---

## 2. All local ports and links

### Isolated Compose demo (`eventripple-demo`)
| Service | Port | URL | Purpose |
| --- | --- | --- | --- |
| **EventRipple Dashboard** (Nginx + React + `/api` + SSE) | `8088` | http://127.0.0.1:8088 | Main app (`Live feed`, `History`, `Feed wording`; admins also see `Send a test`, `Failed events`, `Slack deliveries`) |
| **Backend Health** | `8088` | http://127.0.0.1:8088/actuator/health | Liveness / readiness check through Nginx |
| **Billing desk** (`billing-app`) | `8091` | http://127.0.0.1:8091 | Sends `payment.received` (notable) and `invoice.created` |
| **Sales pipeline** (`crm-app`) | `8092` | http://127.0.0.1:8092 | Sends `customer.added` and `deal.won` (notable) |
| **Help desk** (`support-app`) | `8093` | http://127.0.0.1:8093 | Sends `ticket.opened` and `ticket.closed` |
| **RabbitMQ Management** | `15674` | http://127.0.0.1:15674 | Inspect exchanges, quorum queues, retries, DLQ (`RABBITMQ_USER` / `RABBITMQ_PASSWORD`) |
| **MySQL** (`eventripple-demo`) | `3310` | `127.0.0.1:3310` | Isolated DB volume (`eventripple`, `sample_billing`, `sample_crm`, `sample_support`) |
| **RabbitMQ AMQP** | `5674` | `127.0.0.1:5674` | Broker port for demo containers |

### Local dev stack (when running Option B)
| Service | Port | URL |
| --- | --- | --- |
| Vite React Dashboard | `5173` | http://localhost:5173 |
| Backend API & Health | `8081` | http://localhost:8081/actuator/health |
| Swagger UI (`dev` profile only) | `8081` | http://localhost:8081/swagger-ui/index.html |
| Sample apps | `8091`–`8093` | http://127.0.0.1:8091 · http://127.0.0.1:8092 · http://127.0.0.1:8093 |
| MySQL (dev) | `3308` | `127.0.0.1:3308` |
| RabbitMQ (dev) | `5672` / `15672` | http://127.0.0.1:15672 |

### CI tools
| Service | Port | URL |
| --- | --- | --- |
| Jenkins | `8085` | http://127.0.0.1:8085/job/eventripple/ |
| SonarQube | `9000` | http://127.0.0.1:9000/dashboard?id=eventripple-backend |

---

## 3. Deployed (cloud) URLs & sample apps

*(Cloud deployment lives on branch `feat/cloud-deploy`. Sample apps are not hosted in the cloud — run them locally and point `*_AGGREGATOR_URL` at the Render backend.)*

| Component | URL | Notes |
| --- | --- | --- |
| **Dashboard (Vercel)** | https://eventripple.vercel.app | SPA routes (`/login`, `/register`, `/live`, `/history`, `/rules`, `/emit`, `/failed`, `/deliveries`) |
| **Backend API (Render)** | https://eventripple-backend.onrender.com | Free tier sleeps when idle; first request wakes it |
| **Render Health** | https://eventripple-backend.onrender.com/actuator/health | Returns `UP` |
| **Render Readiness** | https://eventripple-backend.onrender.com/actuator/health/readiness | Returns `UP` when MySQL + RabbitMQ are reachable |
| **Sample apps (local -> cloud)** | http://127.0.0.1:8091 · http://127.0.0.1:8092 · http://127.0.0.1:8093 | Run locally with `*_AGGREGATOR_URL=https://eventripple-backend.onrender.com` and service tokens signed with the cloud `JWT_SECRET` |

---

## 4. Database links & Prisma Studio

### Open Prisma Studio (visual table viewer)

Run from the repo root (read-only browsing — **never** run `prisma migrate` or `prisma db push`; Flyway owns the schema):

```bash
# View dev DB (port 3308)
cd /Users/mayur/eventripple
set -a && source .env && set +a
DB_URL=$(node -e 'console.log(`mysql://${encodeURIComponent(process.env.DB_USER)}:${encodeURIComponent(process.env.DB_PASSWORD)}@127.0.0.1:${process.env.DB_PORT}/${encodeURIComponent(process.env.DB_NAME)}`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port "${DB_VIEWER_PORT:-5556}"
```

```bash
# View isolated Compose demo DB (port 3310)
cd /Users/mayur/eventripple
set -a && source .env && set +a
DB_URL=$(node -e 'console.log(`mysql://${encodeURIComponent(process.env.DB_USER)}:${encodeURIComponent(process.env.DB_PASSWORD)}@127.0.0.1:3310/${encodeURIComponent(process.env.DB_NAME)}`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5557
```

- **Prisma Studio (dev DB):** http://localhost:5556
- **Prisma Studio (demo DB):** http://localhost:5557

### Key tables to show during a demo
- **Aggregator (`eventripple`):** `activity_event` (raw events, status, retry count), `outbox_event` (transactional outbox relay), `feed_item` (rendered sentences, `notable` flag), `feed_template` (wording rules & version), `feed_facet` (filter dropdown values), `failed_event` (DLQ / replay queue), `notification_delivery` (Slack delivery log & retries), `app_user` (BCrypt users & `ADMIN`/`USER` roles), `flyway_schema_history`.
- **Sample apps (`sample_billing`, `sample_crm`, `sample_support`):** `business_record`, `outbox_entry`, `app_user`, `flyway_schema_history`.

### Schema & migration files
- Backend Flyway migrations: [backend/src/main/resources/db/migration/](backend/src/main/resources/db/migration/)
- Flyway immutability checksums: [ci/flyway-checksums.sha256](ci/flyway-checksums.sha256)
- Sample-app init script (Compose): [scripts/mysql-init/01-sample-schemas.sh](scripts/mysql-init/01-sample-schemas.sh)

### Quick SQL table check (demo DB)
```bash
set -a && source .env && set +a
docker exec -e MYSQL_PWD="$DB_PASSWORD" eventripple-demo-mysql-1 \
  mysql -u"$DB_USER" "$DB_NAME" -e "SHOW TABLES; SELECT id, source, type, status, attempts FROM activity_event ORDER BY id DESC LIMIT 10;"
```

---

## 5. Backend test & quality report links

| Report | Live / Jenkins URL | Local generated file | What it proves & why it exists |
| --- | --- | --- | --- |
| **JaCoCo Code Coverage** | http://127.0.0.1:8085/job/eventripple/lastSuccessfulBuild/artifact/backend/target/site/jacoco/index.html | [backend/target/site/jacoco/index.html](backend/target/site/jacoco/index.html) | Shows line (**≥ 95%**) and branch (**≥ 90%**) coverage across backend code so untested paths fail CI. |
| **PIT Mutation Testing** | http://127.0.0.1:8085/job/eventripple/lastSuccessfulBuild/artifact/backend/target/pit-reports/index.html | [backend/target/pit-reports/index.html](backend/target/pit-reports/index.html) | Mutates bytecode in service classes to verify tests actually catch real bugs (**≥ 85%** killed), not just execute lines. |
| **SonarQube Dashboard** | http://127.0.0.1:9000/dashboard?id=eventripple-backend | Configured via [ci/sonar-project.properties](ci/sonar-project.properties) | Static code analysis, code smells, bugs, vulnerabilities, duplications, and Quality Gate status (`OK`). |
| **SonarQube Issues** | http://127.0.0.1:9000/project/issues?id=eventripple-backend&resolved=false | — | Shows any open/unresolved issues for triage. |
| **GitHub Actions JaCoCo Artifact** | https://github.com/Mayur-k-s/eventripple/actions | Run **Summary → Artifacts → `backend-jacoco-report`** | Downloadable JaCoCo report produced on every PR and push to `main`. |
| **Swagger / OpenAPI** | http://localhost:8081/swagger-ui/index.html | `dev` profile only | Interactive API docs for testing endpoints with an **Authorize** Bearer JWT button. |

**Commands to regenerate backend reports:**
```bash
cd backend
./mvnw -B clean verify
./mvnw -B org.pitest:pitest-maven:mutationCoverage
```

---

## 6. Frontend test & report links

| Report | Local generated file | How to regenerate | What it proves & why it exists |
| --- | --- | --- | --- |
| **Vitest Coverage (V8)** | [frontend/coverage/index.html](frontend/coverage/index.html) | `cd frontend && npm run test:coverage` | Proves real behavior coverage (**≥ 90%** on statements, branches, functions, and lines), including files no test imports. |
| **Playwright HTML Report** | [frontend/playwright-report/index.html](frontend/playwright-report/index.html) | `cd frontend && npm run test:e2e` *(or `npx playwright show-report`)* | End-to-end real-browser proof across Live feed, History filters, auth, drawer, shortcuts, failed replay, Slack deliveries, and sample apps. |
| **E2E Screenshots (360 px & 1440 px)** | `frontend/test-results/screenshots/` | Generated by `frontend/e2e/full-az.spec.ts` | Proves responsive layout and zero horizontal overflow on phone and desktop widths. |
| **TypeScript Check** | CLI output | `cd frontend && npm run typecheck` | Catches type errors across the entire React app before bundling. |
| **Production Build** | `frontend/dist/` | `cd frontend && npm run build` | Confirms Vite compiles and bundles cleanly (including self-hosted Schibsted Grotesk fonts). |

---

## 7. CI links & all 14 checks explained

### CI links
- **Jenkins Pipeline & Console Logs:** http://127.0.0.1:8085/job/eventripple/
- **Jenkins Pipeline Definition:** [ci/Jenkinsfile](ci/Jenkinsfile)
- **GitHub Repository:** https://github.com/Mayur-k-s/eventripple
- **GitHub Actions Runs:** https://github.com/Mayur-k-s/eventripple/actions
- **CI Reference & Troubleshooting:** [ci/README.md](ci/README.md)

### All 14 checks (what, why, pass threshold, where it runs)

| # | Check | Why it is present | Pass condition | Runs in | Where it lives |
| ---: | --- | --- | --- | --- | --- |
| 1 | **PR title** | Keeps release history and changelog readable via Conventional Commits | Valid prefix (`feat`, `fix`, `refactor`, `test`, `docs`, `chore`, `build`, `ci`, `perf`) + subject | GitHub PR | `.github/workflows/pr-title.yml` |
| 2 | **Commit message** | Enforces Conventional Commits on individual commits (and non-merge commits in merges) | Regex match | Jenkins, GitHub PR | `ci/scripts/check-commit-message.sh`, `.github/workflows/commit-message.yml` |
| 3 | **Flyway unchanged** | Prevents accidentally editing already-applied database migrations | All 9 migration SHA-256 checksums match | Jenkins | `ci/scripts/check-flyway.sh`, `ci/flyway-checksums.sha256` |
| 4 | **Secret scan (Gitleaks)** | Catches accidentally committed passwords, tokens, or keys anywhere in Git history | Exit `0`, `no leaks found` | Jenkins, GitHub PR & `main` | `ci/scripts/run-gitleaks.sh`, `.github/workflows/secret-scan.yml` |
| 5 | **Maven Enforcer** | Ensures consistent Java 25, Maven ≥ 3.9, and zero conflicting dependency versions | All rules pass on `backend` & `sample-apps` | Jenkins, GitHub (via `verify`) | `ci/scripts/check-versions.sh` |
| 6 | **Backend tests & JaCoCo** | Proves API, DB, RabbitMQ, security, and ArchUnit layer rules work with high coverage | `BUILD SUCCESS`, line **≥ 95%**, branch **≥ 90%** | Jenkins, GitHub PR & `main` | `ci/scripts/run-backend-tests.sh`, `.github/workflows/backend-tests-coverage.yml` |
| 7 | **Sample apps tests** | Proves shared `producer-core`, auth/CSRF, outbox, and all 3 sample apps build and pass | `BUILD SUCCESS` (5/5 modules) | Jenkins, GitHub PR & `main` | `ci/scripts/run-sample-apps-tests.sh`, `.github/workflows/sample-apps-tests.yml` |
| 8 | **Frontend checks** | Guarantees clean install (`npm ci`), types, unit test coverage, and production build inside pinned `node:22.20.0` | Exit `0`, coverage **≥ 90%** all 4 metrics | Jenkins | `ci/scripts/run-frontend-checks.sh` |
| 9 | **PIT mutation tests** | Catches weak assertions by ensuring tests fail when service bytecode is mutated | Mutation score **≥ 85%** | Jenkins | `ci/scripts/run-pit.sh` |
| 10 | **SonarQube & Quality Gate** | Finds bugs, vulnerabilities, smells, and enforces quality standards with JaCoCo import | Analysis `SUCCESS`, Quality Gate `OK` | Jenkins (local) | `ci/scripts/run-sonar.sh` |
| 11 | **Docker build** | Verifies production `backend/Dockerfile` builds cleanly as a non-root container | `docker build` exits `0` | Jenkins | `ci/scripts/run-docker-build.sh` |
| 12 | **Trivy image scan** | Catches known OS and `app.jar` CVEs before shipping an image | `0 HIGH`, `0 CRITICAL` (no ignore list) | Jenkins | `ci/scripts/run-trivy-image.sh` |
| 13 | **Isolated smoke test** | Boots the actual built container with fresh MySQL + RabbitMQ and verifies readiness | `/actuator/health` & `/readiness` = `UP` | Jenkins | `ci/scripts/run-smoke-test.sh` |
| 14 | **Actionlint** | Catches syntax and logic mistakes inside `.github/workflows/*.yml` | Exit `0` (0 errors/warnings) | GitHub PR | `ci/scripts/run-actionlint.sh`, `.github/workflows/actionlint.yml` |

---

## 8. Additional reports & engineering docs implemented

These reports aren't inside Jenkins links directly, so keep them handy during a walkthrough:

| Document | Link | Why it exists |
| --- | --- | --- |
| **Performance & Benchmark Report** | [docs/performance-report.md](docs/performance-report.md) | Real query timings, index & partition proof, and analytics latency measured on large datasets (`1M+` rows) to justify design choices (e.g., direct indexed analytics query over a rollup table). |
| **Full A–Z Test Report** | [docs/test-report.md](docs/test-report.md) | Page-by-page, action-by-action, port-by-port E2E verification table (`PASS`/`FAIL`/`NOT TESTED`), outage/idempotency tests, and real bugs caught and fixed. |
| **Frontend Status Report** | [docs/frontend-status.md](docs/frontend-status.md) | Compact inventory of every dashboard route, shared component, sample app, coverage number, and status against `docs/design.md`. |
| **Architecture & Design Doc** | [docs/design.md](docs/design.md) | Complete system architecture, data model, API contracts, security, idempotency, UI design tokens (Section 10), and trade-offs. |
| **Deployment Plan** | [docs/deployment-plan.md](docs/deployment-plan.md) | Local Docker Compose deployment, AWS scaling/rollback plan, and free-tier cloud hosting notes (Vercel, Render, MySQL, CloudAMQP). |
| **AI Engineering Log** | [AI_LOG.md](AI_LOG.md) | Honest, chronological record of every implementation step, mistakes caught and fixed, verification numbers, design decisions, and open items. |
| **Sample-app & README Guide** | [README.md](README.md) | Quickstart, auth bootstrap, isolated `_e2e` database setup, and troubleshooting. |
