# EventRipple — Database Details

Reference for all MySQL instances, databases, tables, schemas, migrations, and read-only viewers used by EventRipple.

> **Schema ownership:** **Flyway** owns all schemas and migrations. If you use Prisma Studio to browse data, treat it as **read-only** — never run `prisma migrate` or `prisma db push`.

---

## 1. MySQL instances

Both stacks run **`mysql:8.4.13.1`** (InnoDB, `utf8mb4`).

| Stack | Container | Host port | Databases |
| --- | --- | --- | --- |
| **Demo** (`eventripple-demo`) | `eventripple-demo-mysql-1` | `127.0.0.1:3310` | `eventripple`, `sample_billing`, `sample_crm`, `sample_support`, `sample_mail`, `sample_hr` |
| **Dev** (`eventripple`) | `eventripple-mysql-1` | `127.0.0.1:3308` | `eventripple`, `eventripple_e2e`, `sample_billing`, `sample_billing_e2e`, `sample_crm`, `sample_crm_e2e`, `sample_support`, `sample_support_e2e` |

*(MySQL system schemas `information_schema`, `mysql`, `performance_schema`, and `sys` are omitted.)*

### Database users & isolation

Each sample producer app has its own database and scoped MySQL user (created by [scripts/mysql-init/01-sample-schemas.sh](../scripts/mysql-init/01-sample-schemas.sh) on fresh volumes, or [scripts/create-sample-schemas.sh](../scripts/create-sample-schemas.sh) on existing volumes without wiping data):

| Database | User | Password env var (in `.env`) | Used by |
| --- | --- | --- | --- |
| `eventripple` | `${DB_USER}` | `DB_PASSWORD` | `app1`, `app2` (backend) |
| `sample_billing` | `billing_app` | `BILLING_DB_PASSWORD` | `billing-app` |
| `sample_crm` | `crm_app` | `CRM_DB_PASSWORD` | `crm-app` |
| `sample_support` | `support_app` | `SUPPORT_DB_PASSWORD` | `support-app` |
| `sample_mail` | `mail_app` | `MAIL_DB_PASSWORD` | `mail-app` |
| `sample_hr` | `hr_app` | `HR_DB_PASSWORD` | `hr-app` |

---

## 2. Tables & schemas

### Aggregator database (`eventripple`, and `eventripple_e2e` on dev)

9 tables managed by Flyway migrations `V1`–`V9` in [backend/src/main/resources/db/migration/](../backend/src/main/resources/db/migration/).

| Table | Purpose | Key columns & constraints |
| --- | --- | --- |
| `activity_event` | Raw ingested events, dedupe key, processing state & retries | `id` PK; `UNIQUE (source, external_id)`; `type`, `actor`, `actor_id`, `subject`, `occurred_at`, `data` (`JSON`), `received_at`; `status` ∈ `('RECEIVED','PROCESSED','FAILED')`; `attempts` (retry count, starts at `0`), `failure_reason`; index `(status, received_at)` |
| `outbox` | Transactional outbox for reliable publishing to RabbitMQ | `id` PK; `event_id` FK → `activity_event.id`; `created_at`, `published_at`; index `(published_at, id)` |
| `feed_item` | Rendered activity feed entries (**partitioned**) | PK `(occurred_at, id)`; `UNIQUE (event_id, occurred_at)`; `source`, `type`, `actor`, `actor_id`, `subject`, `rendered_text`, `icon`, `notable`, `created_at`; indexes on `(id)`, `(type, occurred_at, id)`, `(source, occurred_at, id)`, `(actor, occurred_at, id)`, `(actor_id, occurred_at, id)` |
| `feed_template` | Event wording templates & flags with optimistic locking | `id` PK; `UNIQUE (event_type)`; `template`, `icon`, `notable`, `version`, `updated_at` |
| `notification_delivery` | Slack notification delivery log & retry tracking | `id` PK; `UNIQUE (event_id)` FK → `activity_event.id`; `message`; `status` ∈ `('PENDING','SENT','FAILED')`; `attempts`, `next_attempt_at`, `last_error`, `sent_at`; index `(status, next_attempt_at)` |
| `feed_facet` | Cached filter dropdown values | PK `(kind, value)`; `label` |
| `failed_event` | Dead-letter / failed event queue for manual replay | `id` PK; `UNIQUE (event_id)` FK → `activity_event.id` (nullable for malformed payloads); `source`, `external_id`, `payload` (`TEXT`), `reason`; `status` ∈ `('FAILED','REPLAYED')`; `failed_at`, `replayed_at`; index `(status, failed_at)` |
| `app_user` | Dashboard user accounts & roles (BCrypt hashes) | `id` PK; `UNIQUE (email)`; `display_name`, `password_hash`; `role` ∈ `('ADMIN','USER')`; `created_at` |
| `flyway_schema_history` | Applied Flyway migrations & checksums | Managed automatically by Flyway |

#### Relationships (`eventripple`)

```mermaid
erDiagram
    activity_event ||--o{ outbox : "event_id"
    activity_event ||--o| notification_delivery : "event_id"
    activity_event ||--o| failed_event : "event_id"
    activity_event ||--o{ feed_item : "event_id (no FK due to partitioning)"
```

*(MySQL does not support foreign keys on partitioned tables, so `feed_item.event_id` references `activity_event.id` logically rather than via a DB constraint.)*

#### `feed_item` partitioning

`feed_item` uses `PARTITION BY RANGE COLUMNS (occurred_at)` (defined in [V4__create_feed_item.sql](../backend/src/main/resources/db/migration/V4__create_feed_item.sql), maintained at runtime by `PartitionMaintenanceJob`). Snapshot observed on **2026-12-31**:

| Partition | Upper bound (`LESS THAN`) | Dev `eventripple` rows *(approx)* | Demo `eventripple` rows *(approx)* |
| --- | --- | ---: | ---: |
| `p2026_09` | `2026-10-01 00:00:00.000` | 38,927 | 0 |
| `p2026_10` | `2026-11-01 00:00:00.000` | 328,373 | 0 |
| `p2026_11` | `2026-12-01 00:00:00.000` | 347,694 | 0 |
| `p2026_12` | `2027-01-01 00:00:00.000` | 287,221 | 14 |
| `p2027_01` | `2027-02-01 00:00:00.000` | 0 | 0 |
| `p2027_02` | `2027-03-01 00:00:00.000` | 0 | 0 |
| `p2027_03` | `2027-04-01 00:00:00.000` | 0 | 0 |
| `p_future` | `MAXVALUE` | 0 | 0 |

---

### Sample producer databases (`sample_billing`, `sample_crm`, `sample_support`, `sample_mail`, `sample_hr`, plus `*_e2e` on dev)

4 tables per database managed by Flyway migrations `V1`–`V2` in [sample-apps/producer-core/src/main/resources/db/migration/](../sample-apps/producer-core/src/main/resources/db/migration/).

| Table | Purpose | Key columns & constraints |
| --- | --- | --- |
| `business_record` | Producer app's own domain records (payments, invoices, customers, deals, tickets) | `id` PK; `source`, `type`, `actor`, `actor_id`, `subject`, `data` (`JSON`), `occurred_at`, `created_at` |
| `producer_outbox` | Transactional outbox for sending events to EventRipple | `id` PK; `record_id` FK → `business_record.id`; `UNIQUE (event_id)`; `payload` (`JSON`); `status` ∈ `('PENDING','SENT','FAILED')`; `attempts`, `next_attempt_at`, `last_error`, `sent_at`, `created_at`; index `(status, next_attempt_at, id)` |
| `producer_user` | Producer app login accounts (BCrypt hashes) | `id` PK; `UNIQUE (email)`; `display_name`, `password_hash`, `created_at` |
| `flyway_schema_history` | Applied Flyway migrations & checksums | Managed automatically by Flyway |

```mermaid
erDiagram
    business_record ||--o{ producer_outbox : "record_id"
```

#### Extra HR workflow tables (`sample_hr` only — Flyway `V3`)

Added by [V3__add_hr_leave_workflow.sql](../sample-apps/hr-app/src/main/resources/db/migration/V3__add_hr_leave_workflow.sql) so `hr-app` enforces real roles, server-derived actors, no self-approval, and a validated state machine (`producer-core` `V1`–`V2` stay untouched):

| Table | Purpose | Key columns & constraints |
| --- | --- | --- |
| `hr_user_role` | Per-user HR role assignment (defaults to `EMPLOYEE` when absent) | `user_id` PK FK → `producer_user.id`; `role` ∈ `('EMPLOYEE','HR_ADMIN')`; `assigned_at` |
| `leave_request` | Individual leave requests & lifecycle | `id` PK; `employee_name`, `days` (`1..365`), `leave_type` ∈ `('Annual','Sick','Casual')`; `status` ∈ `('PENDING','APPROVED','REJECTED')`; `requested_by_*` FK → `producer_user.id`; `decided_by_*` FK → `producer_user.id`; `decision_note`; `UNIQUE (request_event_id)`, `UNIQUE (decision_event_id)`; `version` (optimistic locking) |

```mermaid
erDiagram
    producer_user ||--o| hr_user_role : "user_id"
    producer_user ||--o{ leave_request : "requested_by_user_id"
    producer_user ||--o{ leave_request : "decided_by_user_id"
```

---

## 3. Row count snapshot (2026-12-31)

Values come from `information_schema.tables.TABLE_ROWS` (approximate for InnoDB).

### Demo MySQL (`127.0.0.1:3310`)

| Database | Tables & approx. row counts |
| --- | --- |
| `eventripple` | `activity_event` (14), `app_user` (3), `failed_event` (0), `feed_facet` (12), `feed_item` (14), `feed_template` (5), `flyway_schema_history` (9), `notification_delivery` (7), `outbox` (14) |
| `sample_billing` | `business_record` (5), `flyway_schema_history` (2), `producer_outbox` (5), `producer_user` (3) |
| `sample_crm` | `business_record` (5), `flyway_schema_history` (2), `producer_outbox` (5), `producer_user` (2) |
| `sample_support` | `business_record` (2), `flyway_schema_history` (2), `producer_outbox` (2), `producer_user` (2) |
| `sample_mail` | `business_record` (2), `flyway_schema_history` (2), `producer_outbox` (2), `producer_user` (1) |
| `sample_hr` | `business_record` (2), `flyway_schema_history` (2), `producer_outbox` (2), `producer_user` (1) |

### Dev MySQL (`127.0.0.1:3308`)

| Database | Tables & approx. row counts |
| --- | --- |
| `eventripple` | `activity_event` (987,815), `app_user` (3), `failed_event` (0), `feed_facet` (235), `feed_item` (1,002,215), `feed_template` (6), `flyway_schema_history` (9), `notification_delivery` (17), `outbox` (44) |
| `eventripple_e2e` | `activity_event` (238), `app_user` (9), `failed_event` (12), `feed_facet` (288), `feed_item` (237), `feed_template` (46), `flyway_schema_history` (9), `notification_delivery` (66), `outbox` (249) |
| `sample_billing` | `business_record` (15), `flyway_schema_history` (2), `producer_outbox` (15), `producer_user` (2) |
| `sample_billing_e2e` | `business_record` (25), `flyway_schema_history` (2), `producer_outbox` (25), `producer_user` (1) |
| `sample_crm` | `business_record` (9), `flyway_schema_history` (2), `producer_outbox` (9), `producer_user` (1) |
| `sample_crm_e2e` | `business_record` (25), `flyway_schema_history` (2), `producer_outbox` (25), `producer_user` (1) |
| `sample_support` | `business_record` (12), `flyway_schema_history` (2), `producer_outbox` (12), `producer_user` (1) |
| `sample_support_e2e` | `business_record` (25), `flyway_schema_history` (2), `producer_outbox` (25), `producer_user` (1) |

---

## 4. Flyway migrations

| Scope | Files |
| --- | --- |
| **Backend (`eventripple`)** | `V1__baseline.sql`, `V2__create_activity_event.sql`, `V3__create_outbox.sql`, `V4__create_feed_item.sql`, `V5__create_feed_template.sql`, `V6__create_notification_delivery.sql`, `V7__create_feed_facet.sql`, `V8__create_failed_event.sql`, `V9__create_app_user.sql` |
| **Sample apps (`sample_*`)** | `V1__create_producer_tables.sql`, `V2__create_producer_user.sql` |
| **Immutability guard** | [ci/flyway-checksums.sha256](../ci/flyway-checksums.sha256) (checked in CI by `ci/scripts/check-flyway.sh`) |

---

## 5. View tables with Prisma Studio

Run directly on the host machine (one database per port; read-only browsing).

```bash
cd /Users/mayur/eventripple
set -a && source .env && set +a

# Dev eventripple (port 3308 -> http://localhost:5556)
DB_URL=$(node -e 'console.log(`mysql://${encodeURIComponent(process.env.DB_USER)}:${encodeURIComponent(process.env.DB_PASSWORD)}@127.0.0.1:${process.env.DB_PORT}/${encodeURIComponent(process.env.DB_NAME)}`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5556

# Demo eventripple (port 3310 -> http://localhost:5557)
DB_URL=$(node -e 'console.log(`mysql://${encodeURIComponent(process.env.DB_USER)}:${encodeURIComponent(process.env.DB_PASSWORD)}@127.0.0.1:3310/${encodeURIComponent(process.env.DB_NAME)}`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5557

# Demo sample_billing (port 3310 -> http://localhost:5558)
DB_URL=$(node -e 'console.log(`mysql://billing_app:${encodeURIComponent(process.env.BILLING_DB_PASSWORD)}@127.0.0.1:3310/sample_billing`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5558

# Demo sample_crm (port 3310 -> http://localhost:5559)
DB_URL=$(node -e 'console.log(`mysql://crm_app:${encodeURIComponent(process.env.CRM_DB_PASSWORD)}@127.0.0.1:3310/sample_crm`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5559

# Demo sample_support (port 3310 -> http://localhost:5560)
DB_URL=$(node -e 'console.log(`mysql://support_app:${encodeURIComponent(process.env.SUPPORT_DB_PASSWORD)}@127.0.0.1:3310/sample_support`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5560

# Demo sample_mail (port 3310 -> http://localhost:5561)
DB_URL=$(node -e 'console.log(`mysql://mail_app:${encodeURIComponent(process.env.MAIL_DB_PASSWORD)}@127.0.0.1:3310/sample_mail`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5561

# Demo sample_hr (port 3310 -> http://localhost:5562)
DB_URL=$(node -e 'console.log(`mysql://hr_app:${encodeURIComponent(process.env.HR_DB_PASSWORD)}@127.0.0.1:3310/sample_hr`)')
npx --yes prisma@7.10.0 studio --url "$DB_URL" --port 5562
```

*(Running Prisma Studio in Docker hits a `403` origin mismatch on `/bff` requests through a TCP forwarder; always run it on the host machine.)*

---

## 6. Quick SQL inspection commands

```bash
# List all non-system databases & tables in demo MySQL
docker exec eventripple-demo-mysql-1 sh -c \
  'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SELECT table_schema, table_name, table_rows FROM information_schema.tables WHERE table_schema NOT IN (\"information_schema\",\"performance_schema\",\"mysql\",\"sys\") ORDER BY table_schema, table_name;"'

# Inspect recent ingested events (demo)
set -a && source .env && set +a
docker exec -e MYSQL_PWD="$DB_PASSWORD" eventripple-demo-mysql-1 \
  mysql -u"$DB_USER" "$DB_NAME" -e "SELECT id, source, type, status, attempts FROM activity_event ORDER BY id DESC LIMIT 10;"

# Inspect feed_item partitions (dev or demo)
docker exec eventripple-demo-mysql-1 sh -c \
  'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SELECT table_schema, partition_name, partition_description, table_rows FROM information_schema.partitions WHERE table_name=\"feed_item\" ORDER BY table_schema, partition_ordinal_position;"'
```
