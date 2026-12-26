# EventRipple — Phase 5 Performance Report

Date: 26 Dec 2026  
Environment: macOS (local Docker), Java 25 (Temurin), Spring Boot 4.2.1, MySQL 8.4.13.1 (`eventripple-mysql-1`), RabbitMQ 4.4.2-management (`eventripple-rabbitmq-1`, 7 quorum queues), `k6 v2.4.0`.  
Dataset size tested: **10 lakh (`1,000,006`) rows**. **1 lakh (`100,000`) rows was not measured separately.**  
Notifier mode verified before every `k6` run: **`mock`** (`MockFeedNotifier`, no `SLACK_WEBHOOK_URL` or `eventripple.notify.mode` override in `.env` or running process env).

---

## 1. Dataset & Seeding

- Script: [`scripts/seed-1m.mjs`](../scripts/seed-1m.mjs) (guarded by `ALLOW_DEV_SEED=true` and local `DB_HOST` allow-list: `localhost`, `127.0.0.1`, `::1`, `mysql`).
- Both guards were verified before seeding:
  - Missing `ALLOW_DEV_SEED` → `ERROR: Refusing to seed: set ALLOW_DEV_SEED=true explicitly.`
  - `DB_HOST=prod.example.com` → `ERROR: Refusing to seed: DB_HOST='prod.example.com' is not local.`
- Command run: `ALLOW_DEV_SEED=true DB_HOST=127.0.0.1 node scripts/seed-1m.mjs --count 1000000 --batch 2000`
- **Seeding time:** **200.57 s** (**4,986 rows/s** average; started at 23,643 rows/s at 100k and slowed naturally as secondary indexes grew beyond cache).
- **Seeded totals (added to 6 original dev rows):**
  - `activity_event`: **1,000,006** (`status = 'PROCESSED'` for all 1,000,006 rows)
  - `feed_item`: **1,000,006**
  - `outbox`: **6** (unchanged — 0 seeded outbox rows)
  - `notification_delivery`: **2** (unchanged — 0 seeded notification rows)
  - `feed_facet`: **224** (7 original + 217 seeded facets)
- **Sources (only `billing`, `crm`, `support`):**
  - `billing`: `500,476` (50.0%)
  - `crm`: `299,464` (29.9%)
  - `support`: `200,066` (20.0%)
- **Time range (UTC):** `2026-09-27 12:55:05.024` .. `2026-12-26 12:54:53.857`
  - `future_occurred_at = 0`, `future_created_at = 0`
  - `created_at` spread with `occurred_at` (`received_at = min(occurred_at + 0..1500ms, now - 30s)`) so seeded rows do not look new to `/api/feed/updates`.
- **Partitions (`ANALYZE TABLE activity_event, feed_item, feed_facet` run before `EXPLAIN`):**

| Partition | Est. rows | Data (MB) | Index (MB) |
|---|---:|---:|---:|
| `p2026_09` | 38,927 | 10.5 | 14.1 |
| `p2026_10` | 328,373 | 92.8 | 99.4 |
| `p2026_11` | 347,694 | 89.7 | 97.4 |
| `p2026_12` | 252,611 | 76.6 | 87.3 |
| `p2027_01`–`p2027_03`, `p_future` | 0 | 0.0 | 0.1 each |

---

## 2. Disk Usage

| Measurement | Before seed | After 1M seed | Delta |
|---|---:|---:|---:|
| `/var/lib/mysql/eventripple` (container `du -sh`) | `2.5M` | **`898M`** | **`+895.5M`** |
| Docker `/var/lib/mysql` used (`df -h`) | `57G` (808G avail) | `58G` (807G avail) | `~1G` |
| `information_schema` `feed_item` (data + index) | — | **`568.2 MB`** (269.7 + 298.5) | — |
| `information_schema` `activity_event` (data + index) | — | **`275.1 MB`** (191.8 + 83.3) | — |

Real footprint (`~896 MB`) was well below the pre-seed estimate of `1.5–2.5 GB`.

---

## 3. Small-Batch Cleanup Verification (before 1M load)

Before loading 10 lakh rows, both cleanup scripts were tested on a small batch (`20` `seed-v1-` rows + `3` `k6-v1-` rows including `1` unpublished outbox/`RECEIVED` row, `1` `notification_delivery` row, and `3` synthetic facets):

1. `scripts/cleanup-k6.sql` **aborted as designed** while `k6-v1-test-3` was unpublished/`RECEIVED`:
   `ERROR 1644 (45000): Aborting k6 cleanup: unpublished outbox rows or RECEIVED events still remain for k6-v1-%`
2. After marking `k6-v1-test-3` published/`PROCESSED`:
   - `scripts/cleanup-seed.sql`: deleted `20` `feed_item`, `20` `activity_event`, `24` unused `feed_facet`.
   - `scripts/cleanup-k6.sql`: deleted `1` `notification_delivery`, `3` `outbox`, `2` `feed_item`, `3` `activity_event`, `3` unused `feed_facet`.
3. Verified exact original rows remained intact: `activity_event: 6` (IDs `1, 3, 4, 5, 6, 7`), `feed_item: 6`, `outbox: 6`, `notification_delivery: 2`, `feed_facet: 7`.

---

## 4. `EXPLAIN ANALYZE` on 1,000,006 Rows (after `ANALYZE TABLE`)

| # | Query shape | Plan / index used | Actual time |
|---|---|---|---:|
| 1 | First page (`ORDER BY occurred_at DESC, id DESC LIMIT 51`) | `PRIMARY (reverse)` | **2.52 ms** |
| 2 | Deep page (~500k deep: `2026-11-11 13:46:00.729`, `id=373182`) | `PRIMARY (reverse)` range scan | **0.79 ms** |
| 3 | Filter: `type = 'invoice.created'` | `idx_feed_item_type_occurred_id (reverse)` | **1.45 ms** |
| 4 | Filter: `source = 'billing'` | `idx_feed_item_source_occurred_id (reverse)` | **0.12 ms** |
| 5 | Filter: `actor_id = 'u-seed-001'` (heavy actor) | `idx_feed_item_actor_id_occurred_id (reverse)` | **2.59 ms** |
| 6 | Filter: `actor_id IS NULL AND actor = 'system-billing'` | `idx_feed_item_actor_occurred_id (reverse)` | **0.94 ms** |
| 7 | Filter: date range (`2026-11-01` .. `2026-12-01`) | `PRIMARY (reverse)`, **partition `p2026_11` only** | **0.05 ms** |
| 8 | Combined: `source = 'billing' AND type = 'invoice.created'` | `idx_feed_item_type_occurred_id (reverse)` | **0.09 ms** |
| 9 | Combined: `type = 'invoice.created'` + 1-month date range | `PRIMARY (reverse)` (238 rows read) | **0.32 ms** |
| 10 | Combined: `actor_id = 'u-seed-001'` + 1-month date range | `PRIMARY (reverse)` (977 rows read) | **1.15 ms** |
| 11 | Combined: `source = 'billing'` + 1-month date range | `PRIMARY (reverse)` (101 rows read) | **0.09 ms** |
| 12 | Updates: `id > 1000028 ORDER BY id ASC LIMIT 51` | `idx_feed_item_id` (0 rows) | **0.03 ms** |
| 13 | Updates: `id > 999928 ORDER BY id ASC LIMIT 51` | `idx_feed_item_id` (51 rows) | **7.72 ms** |
| 14 | **BEFORE — `currentWatermark` (`MAX(id) WHERE created_at <= :cutoff`)** | **Full table scan (1,000,006 rows)** | **2,142 ms** |
| 14b | **AFTER — `currentWatermark` (`SELECT id ... ORDER BY id DESC LIMIT 1`)** | **`idx_feed_item_id (reverse)` (1 row)** | **2.25 ms cold / 0.03 ms warm** |
| 15 | Rare actor: `actor_id = 'u-seed-200'` | `idx_feed_item_actor_id_occurred_id (reverse)` | **0.68 ms** |

**Partition pruning check:**
- Query with 1-month date filter (#16): `partitions = p2026_11` only.
- Query without date filter (#17): scans all 8 partitions (`p2026_09..p2027_03, p_future`) via `idx_feed_item_actor_id_occurred_id` backward scan — still sub-3 ms.

### Index Decision

**No new index migration (`V8`) was added.** All feed and update queries already run in **0.03–7.72 ms** on existing indexes. The single bottleneck — `FeedQueryRepository.currentWatermark()` doing a **2,142 ms full table scan** on every `GET /api/feed` and `GET /api/feed/updates` request — was fixed with a mathematically equivalent query rewrite using the existing `idx_feed_item_id` index:

```sql
-- Before (2,142 ms full table scan):
SELECT COALESCE(MAX(id), 0) FROM feed_item WHERE created_at <= :cutoff

-- After (0.03 ms warm / 2.25 ms cold backward scan of idx_feed_item_id):
SELECT id FROM feed_item WHERE created_at <= :cutoff ORDER BY id DESC LIMIT 1
```

Both queries returned the exact same value (`1000028`).

---

## 5. `k6` Load Test Results (`scripts/k6/feed-and-ingest.js`)

Targets from `docs/design.md`:
- `GET /api/feed` p95: **`< 200 ms`**
- `POST /api/events` p95 (100 req/s burst): **`< 150 ms`**

> **Note on volume:** All results below are at **10 lakh (`1,000,006`) rows**. **1 lakh (`100,000`) rows was not measured separately.**

### Official Run (single fixed instance on `:8081`, PID `98404`)

All other EventRipple instances were stopped first (`ps` confirmed `1` running process, ports `8081`/`8082` checked). `mock` notifier mode was confirmed before starting (`no notify/slack env override`, defaults to `application.yml` `mode: mock`). All 7 RabbitMQ quorum queues were `0` before the run.

- `feed_reads`: **10 VUs for 30s** (**17,746 requests**, `~592 req/s`)
- `event_ingest`: **100 req/s for 20s** (**1,996 requests**; 5 dropped iterations)

| Metric | Target | Official Measured | Result |
|---|---:|---:|---|
| `GET /api/feed` (`feed_reads`) p95 | `< 200 ms` | **`35.12 ms`** (avg `16.79 ms`, p99 `63.32 ms`) | **✓ PASS (5.7x under)** |
| — `feed_first_page_ms` p95 | `< 200 ms` | **`35.12 ms`** (avg `16.65 ms`) | ✓ PASS |
| — `feed_deep_page_ms` (~500k) p95 | `< 200 ms` | **`34.94 ms`** (avg `16.98 ms`) | ✓ PASS |
| — `feed_filtered_ms` p95 | `< 200 ms` | **`35.90 ms`** (avg `17.02 ms`) | ✓ PASS |
| — `feed_updates_ms` p95 | `< 200 ms` | **`32.01 ms`** (avg `15.91 ms`) | ✓ PASS |
| `POST /api/events` (`event_ingest`) p95 | `< 150 ms` | **`98.18 ms`** (avg `24.96 ms`, p99 `189.85 ms`) | **✓ PASS** |
| `http_req_failed` (`feed_reads`) | `< 1%` | **`0.00%`** (0 / 17,746) | ✓ PASS |
| `http_req_failed` (`event_ingest`) | `< 1%` | **`0.35%`** (7 / 1,996 — all HTTP `500`, `source=crm`) | ✓ PASS |
| `http_req_failed` (combined) | `< 1%` | **`0.03%`** (7 / 19,742) | ✓ PASS |
| Queue + outbox drain time after `k6` | — | **`16 s`** (1,989 events, `0` DLQ) | ✓ Drained |

**Drain progression after `k6` finished:**
- `t+3s`: `outbox_pending=158`, `received_pending=851`, `work_q=711`, `retry_q=0`, `dlq_q=0`
- `t+8s`: `outbox_pending=0`, `received_pending=597`, `work_q=619`, `retry_q=0`, `dlq_q=0`
- `t+12s`: `outbox_pending=0`, `received_pending=254`, `work_q=324`, `retry_q=0`, `dlq_q=0`
- `t+16s`: `outbox_pending=0`, `received_pending=0`, `work_q=0`, `retry_q=0`, `dlq_q=0`

**Observed `500` errors during official ingest burst (before deadlock fix):**  
All **7** failed `POST /api/events` requests occurred at `21:54:50.802–807` (`16:24:50 UTC`) and logged `MySQL ErrorCode: 1213, SQLState: 40001` (`CannotAcquireLockException: Deadlock found when trying to get lock; try restarting transaction`) on `insert into outbox`.

`SHOW ENGINE INNODB STATUS` confirmed the exact cycle under `REPEATABLE-READ`:
- **Tx (1) (`POST /api/events`):** held `X` record lock on `outbox` `PRIMARY id=3540`, waiting for `X locks gap before rec insert intention` on `idx_outbox_published_id` (`heap no 2`, boundary after `published_at IS NULL`).
- **Tx (2) (`OutboxRelay`):** held `X locks gap before rec` on `idx_outbox_published_id` (`heap no 2`) from `SELECT ... WHERE published_at IS NULL ORDER BY id ASC LIMIT 100 FOR UPDATE SKIP LOCKED`, waiting for `X` lock on `PRIMARY id=3540` during `UPDATE outbox SET published_at = ... WHERE id IN (3502..3532)`. InnoDB rolled back Tx (1).

**Fix applied:**
1. Switched `OutboxRelay`, `NotificationSender`, `UnprocessedEventSweeper`, and `OutboxCleanupJob` (each batch delete) to **`READ COMMITTED`** (`binlog_format = ROW`), eliminating gap locks on their polling/cleanup queries. (`EventRenderService` uses a `PRIMARY KEY` point lookup, so no gap lock.)
2. Added a **3-attempt deadlock retry** (`ErrorCode 1213`, 10–25ms jittered backoff) outside the failed transaction in `EventIngestService`, preserving `1062` duplicate handling (`202`).

### Post-Deadlock-Fix Verification Run (1 instance `:8081`, PID `1124`, same settings)

Same settings as the official run: **10 VUs for 30s** (`feed_reads`), **100 req/s for 20s** (`event_ingest`), `mock` mode verified, all 7 RabbitMQ queues `0` before start.

| Metric | Target | Measured | Result |
|---|---:|---:|---|
| `GET /api/feed` (`feed_reads`, 8,275 reqs) p95 | `< 200 ms` | **`88.70 ms`** (avg `36.69 ms`, p99 `243.36 ms`) | **✓ PASS** |
| — `feed_first_page_ms` p95 | `< 200 ms` | `79.58 ms` | ✓ PASS |
| — `feed_deep_page_ms` (~500k) p95 | `< 200 ms` | `91.46 ms` | ✓ PASS |
| — `feed_filtered_ms` p95 | `< 200 ms` | `93.50 ms` | ✓ PASS |
| — `feed_updates_ms` p95 | `< 200 ms` | `90.05 ms` | ✓ PASS |
| `POST /api/events` (`event_ingest`, 1,973 reqs, 27 dropped) p95 | `< 150 ms` | **`110.37 ms`** (avg `34.44 ms`, p99 `453.41 ms`) | **✓ PASS** |
| `http_req_failed` (combined, 10,248 reqs) | `< 1%` | **`0.00%` (0 / 10,248)** | **✓ PASS** |
| Deadlocks / retries | `0` | **`0` new InnoDB deadlocks** (timestamp stayed `16:24:50`), **`0` retry warnings** | **✓ PASS** |
| Queue + outbox drain time after `k6` | — | **`42 s`** (1,973 events, `0` DLQ) | ✓ Drained |

*(Notable `notification_delivery` rows in this run: `360` total — `141` sent, `219` `PENDING` at drain — ~360 s / ~6 min total at Slack's ~1 msg/s limit, ~219 s remaining at drain. This slower run did **not** repeat in the 3 clean runs below; its exact cause was not verified because no CPU snapshot was captured during it.)*

### Repeated Clean-State Verification (3 Consecutive Runs — Official Post-Fix Figures)

Single fixed instance on `:8081` (PID `4437`), `mock` mode confirmed, `outbox_pending=0`, `events_received=0`, `nd_pending=0`, `k6_events=0`, all 7 RabbitMQ queues `0` before **every** run. Identical settings each time: **10 VUs for 30s** (`feed_reads`), **100 req/s for 20s** (`event_ingest`), followed by queue drain check, InnoDB deadlock check, and `scripts/cleanup-k6.sql`.

| Run | Reads completed | Feed p95 (`< 200 ms`) | Feed avg / p99 | Ingest p95 (`< 150 ms`) | Ingest avg / p99 | Failures | Dropped iters | Drain time | New InnoDB deadlocks |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **Rep 1** | **23,569** | **`19.86 ms`** ✓ | 12.60 / 33.11 ms | **`10.67 ms`** ✓ | 8.02 / 40.51 ms | **0 / 25,568** (0.00%) | 2 | **10 s** | **0** |
| **Rep 2** | **24,100** | **`18.91 ms`** ✓ | 12.31 / 28.28 ms | **`8.75 ms`** ✓ | 6.34 / 12.42 ms | **0 / 26,101** (0.00%) | 0 | **10 s** | **0** |
| **Rep 3** | **24,953** | **`17.57 ms`** ✓ | 11.89 / 27.11 ms | **`9.60 ms`** ✓ | 6.47 / 14.12 ms | **0 / 26,954** (0.00%) | 0 | **9 s** | **0** |

- **Totals across all 3 runs:** **72,622** feed reads + **6,001** ingested events = **78,623 requests**, **0 failures (`0.00%`)**, **0 new InnoDB deadlocks** (`LATEST DETECTED DEADLOCK` stayed at `2026-12-26 16:24:50`), **0 deadlock retry warnings** in app logs, **`0` DLQ**.
- **Per-query feed p95 range across the 3 runs:** first page `17.26–19.72 ms`, deep page (~500k) `17.64–20.48 ms`, filtered `18.02–19.89 ms`, updates `16.53–18.68 ms`.
- **Host load snapshots before each run:** Rep 1 `2.71` (`spotlightknowledged.updater` `16.7%`), Rep 2 `4.96` (`VirtualMachine` `43.3%`, `WhatsApp` `30.6%`), Rep 3 `5.47` (`VirtualMachine` `163.2%`, `corespotlightd` `35.7%`). Even with those background host spikes, latency remained flat (`17.57–19.86 ms` feed, `8.75–10.67 ms` ingest).
- **Cleanup & Slack pacing:** `cleanup-k6.sql` removed `349` notifications / `1,999` events (Rep 1), `340` / `2,001` (Rep 2), and `340` / `2,001` (Rep 3), with `k6_left=0` and `nd_pending=0` verified before each next run. At Slack's **~1 msg/s** limit, `340–349` notable notifications per 20s burst take **~5 min 40 s – 5 min 49 s**.
- **Slowdown conclusion:** The earlier `88.70 ms` feed / `110.37 ms` ingest / `42 s` drain run did **not** repeat across 3 consecutive runs; no code change is warranted.

**Slack notification pacing (~1 message per second):**  
Because `invoice.created` is `notable=true` in the local dev `feed_template`, the official run created **336** `notification_delivery` rows (`50` marked `SENT` by `MockFeedNotifier` during/immediately after the run, and **`286` still `PENDING`** when RabbitMQ and `outbox` finished draining at `t+16s`). Under Slack's rate limit of **about 1 message per second** (`NotificationSender` paces at `~1/s`):
- **336** total notable notifications from this 20s burst take **~336 s (~5 min 36 s)** to deliver.
- The **286** rows still `PENDING` at queue drain would take **~286 s (~4 min 46 s)** more to clear.
- (For a real Slack workspace, mark only genuinely rare/important event types as `notable=true` so bursts do not build a multi-minute notification backlog.)

---

### Earlier Runs (NOT like-for-like — kept for history)

> **Important:** The two earlier runs below are **not like-for-like** with the official run above (different VU counts, durations, and instance counts). **The cause of the higher ingest p95 (`66.66 ms` earlier and `98.18 ms` in the official run vs `15.46 ms` in the baseline run) was not verified.** In particular, running a single instance on the official run produced `98.18 ms`, so "two app instances sharing MySQL/RabbitMQ" is **not** a verified explanation.

#### Earlier Run A — Baseline BEFORE `currentWatermark` rewrite (1 instance `:8081`, 5 VUs / 15s, 100 req/s / 15s — *not like-for-like*)
- `feed_reads`: 5 VUs, 15s (**60 requests**)
- `event_ingest`: 100 req/s, 15s (**1,498 requests**; 3 dropped iterations)

| Metric | Target | Measured | Result |
|---|---:|---:|---|
| `GET /api/feed` (`feed_reads`) p95 | `< 200 ms` | **`2.46 s`** (avg `1.30 s`) | **✗ MISS (12.3x over)** |
| — `feed_first_page_ms` p95 | `< 200 ms` | `1.26 s` | ✗ MISS |
| — `feed_deep_page_ms` p95 | `< 200 ms` | `2.46 s` | ✗ MISS |
| — `feed_filtered_ms` p95 | `< 200 ms` | `2.46 s` | ✗ MISS |
| — `feed_updates_ms` p95 | `< 200 ms` | `1.16 s` | ✗ MISS |
| `POST /api/events` (`event_ingest`) p95 | `< 150 ms` | **`15.46 ms`** (avg `9.66 ms`) | **✓ PASS** |
| `http_req_failed` (`event_ingest`) | `< 1%` | `0.60%` (9 / 1,498; HTTP status was not logged in this run) | ✓ PASS |
| Queue + outbox drain time after `k6` | — | **`1 s`** (1,489 events, `0` DLQ) | ✓ Drained |

#### Earlier Run B — Post-fix WITH TWO instances running (`:8082` hit while `:8081` stayed running, 10 VUs / 30s, 100 req/s / 20s — *not like-for-like*)
- `feed_reads`: 10 VUs, 30s (**16,083 requests**, `~536 req/s`)
- `event_ingest`: 100 req/s, 20s (**1,993 requests**; 7 dropped iterations)

| Metric | Target | Measured | Result |
|---|---:|---:|---|
| `GET /api/feed` (`feed_reads`) p95 | `< 200 ms` | **`34.94 ms`** (avg `18.52 ms`, p99 `55.41 ms`) | **✓ PASS** |
| — `feed_first_page_ms` p95 | `< 200 ms` | `34.41 ms` | ✓ PASS |
| — `feed_deep_page_ms` p95 | `< 200 ms` | `36.57 ms` | ✓ PASS |
| — `feed_filtered_ms` p95 | `< 200 ms` | `34.82 ms` | ✓ PASS |
| — `feed_updates_ms` p95 | `< 200 ms` | `33.19 ms` | ✓ PASS |
| `POST /api/events` (`event_ingest`) p95 | `< 150 ms` | **`66.66 ms`** (avg `22.21 ms`, p99 `162.87 ms`) | **✓ PASS** |
| `http_req_failed` (combined) | `< 1%` | `0.00%` (0 / 18,076) | ✓ PASS |
| Queue + outbox drain time after `k6` | — | **`7 s`** (1,993 events, `0` DLQ) | ✓ Drained |

*(Across earlier Runs A and B combined, `613` notable `notification_delivery` rows were created — ~10 min 13 s at Slack's ~1 msg/s limit — before cleanup.)*

---

## 6. Post-Test State & Cleanup Instructions

- **Earlier Runs A + B cleanup:** `scripts/cleanup-k6.sql` deleted `613` `notification_delivery`, `3,482` `outbox`, `3,482` `feed_item`, `3,482` `activity_event`, `0` unused facets.
- **Official Run cleanup (after all 7 RabbitMQ queues reached `0`):** `scripts/cleanup-k6.sql` deleted `336` `notification_delivery`, `1,989` `outbox`, `1,989` `feed_item`, `1,989` `activity_event`, `0` unused facets.
- **Post-Deadlock-Fix Run cleanup:** `scripts/cleanup-k6.sql` deleted `360` `notification_delivery`, `1,973` `outbox`, `1,973` `feed_item`, `1,973` `activity_event`, `0` unused facets.
- **3-Run Clean-State Verification cleanup:** deleted `349` / `1,999` (Rep 1), `340` / `2,001` (Rep 2), and `340` / `2,001` (Rep 3), leaving `k6_left = 0` and `nd_pending = 0`.
- **Final DB state verified:** `activity_event: 1,000,006`, `feed_item: 1,000,006`, `outbox: 6`, `notification_delivery: 2`, `feed_facet: 224`, `remaining_k6_events: 0`, `remaining_seed_events: 1,000,000`.
- All **1,000,000 seeded rows (`seed-v1-`)** and **6 original dev rows** were **kept** as requested.
- To remove seeded rows later:
  ```bash
  docker exec -i eventripple-mysql-1 sh -c 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"' < scripts/cleanup-seed.sql
  ```
- To remove `k6` rows after another benchmark run (only after queue and outbox drain):
  ```bash
  docker exec -i eventripple-mysql-1 sh -c 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"' < scripts/cleanup-k6.sql
  ```
