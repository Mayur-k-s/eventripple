# EventRipple End-to-End Test Report

Date: 29 Dec 2026
Branch: `ci-coverage-docs`
Environments tested: isolated `eventripple_e2e`, `sample_billing_e2e`, `sample_crm_e2e`, `sample_support_e2e` databases (dev database `eventripple` was never written to during E2E testing). Mock Slack mode (`EVENTRIPPLE_NOTIFY_MODE=mock`). Tokens minted at run time (HS256, never saved to `.env`).

## 1. Ports and Infrastructure

| Component / Port | Status | Evidence |
| --- | --- | --- |
| Vite dev server (`http://localhost:5173`) | PASS | HTTP `200` in `full-az.spec.ts` (`ports and health endpoints are up`) |
| Aggregator backend (`http://127.0.0.1:8081/actuator/health`) | PASS | HTTP `200` during E2E and after restoring dev instance |
| Billing sample app (`http://127.0.0.1:8091/api/app-info`) | PASS | HTTP `200`, `data-source="billing"`, Amount & Currency visible |
| CRM sample app (`http://127.0.0.1:8092/api/app-info`) | PASS | HTTP `200`, `data-source="crm"`, Amount & Currency visible |
| Support sample app (`http://127.0.0.1:8093/api/app-info`) | PASS | HTTP `200`, `data-source="support"`, Amount & Currency hidden after CSS fix |
| MySQL (`eventripple-mysql-1`, port `3308`) | PASS | Running; `eventripple_e2e` + `sample_{billing,crm,support}_e2e` created with scoped grants |
| RabbitMQ (`eventripple-rabbitmq-1`, ports `5672`/`15672`) | PASS | Running; all queues verified at `0` messages before & after E2E swap |

## 2. Dashboard Pages and Flows (Playwright, real Chromium)

| Page / Flow | Role | Status | Evidence |
| --- | --- | --- | --- |
| Token gate (`/`) — invalid, expired, `SERVICE`-only token errors | Unauth | PASS | `full-az.spec.ts`: alert shown for all three; `SERVICE` shows `"Use an admin or member token"` |
| Live feed (`/live`) — SSE arrival without reload, rendered template text | Admin/Member | PASS | `live-feed.spec.ts` (3/3 runs) |
| Live feed (`/live`) — mocked `500` server error state | Admin | PASS | `full-az.spec.ts`: `"Can't load events right now."` |
| Analytics strip (`Last 24 hours`) | Member/Admin | PASS | `analytics.spec.ts` (3/3 runs) + `EXPLAIN ANALYZE` on `1,000,037`-row dev DB |
| Event detail drawer (`GET /api/events/{id}`) | Member/Admin | PASS | `event-detail.spec.ts` (3/3 runs): member hides `data`/`failureReason`/`lastError`; admin sees raw JSON |
| Feed keyboard shortcuts (`j`, `k`, `Enter`, `?`, `/`, `Escape`) | Member/Admin | PASS | `shortcuts.spec.ts` (3/3 runs) + unit tests |
| History (`/history`) — person (`actorId` & `actor`), source, type, date range, combination | Member | PASS | `history-filters.spec.ts` (3/3 runs) |
| Rule editor (`/rules`) — read-only for member | Member | PASS | `full-az.spec.ts`: `"Only admins can change rules."` |
| Rule editor (`/rules`) — create and delete with inline confirm | Admin | PASS | `full-az.spec.ts`: `Create rule` → `Save changes` → `Delete rule` → `Confirm delete` |
| Emit test event (`/emit`) — member denied, admin sends | Member/Admin | PASS | `full-az.spec.ts`: member sees no-permission; admin submits & sees accepted status |
| Failed events (`/failed`) — member `403`, admin views reason/attempts, cancels & confirms replay, processes once | Member/Admin | PASS | `failed-events.spec.ts` (3/3 runs) + `FailedEventIntegrationTest` (incl. double-replay `202`/`409`) |
| Slack deliveries (`/deliveries`) — member `403`, admin sees `SENT` delivery & filters by status | Member/Admin | PASS | `slack-deliveries.spec.ts` (3/3 runs) |
| Navigation & role visibility | Member/Admin | PASS | `full-az.spec.ts`: member rail hides Emit/Failed/Deliveries; direct URLs show no-permission |
| Responsive layout (`360px` & `1440px`, zero horizontal overflow) | Both | PASS | 20 screenshots captured under `frontend/test-results/screenshots/`; `scrollWidth - innerWidth <= 1` on all pages |
| Console errors, `pageerror`, unexpected HTTP `>= 400` | Both | PASS | Tracked in `full-az.spec.ts`; zero unexpected errors |

## 3. Sample Apps & Outage Recovery

| Test | Status | Evidence |
| --- | --- | --- |
| Billing (`8091`): `Create invoice` & `Record payment` | PASS | Both reached `SENT`, `feed_item` count `= 1` each, `notable` = `0`/`1`, green `billing` badge |
| CRM (`8092`): `Add customer` & `Mark deal won` | PASS | Both reached `SENT`, `feed_item` count `= 1` each, `notable` = `0`/`1`, violet `crm` badge |
| Support (`8093`): `Open ticket` & `Close ticket` | PASS | Both reached `SENT`, `feed_item` count `= 1` each, `notable` = `0`/`0`, amber `support` badge, Amount/Currency hidden |
| Aggregator outage (`:8081` stopped) → send from all 3 apps → restart `:8081` | PASS | All 3 stayed `PENDING` (`attempts=2`, `feed_rows_during_outage=0`), then recovered to `SENT` (`attempts=7`) with `COUNT(*) = 1` each in `eventripple_e2e.feed_item` |

## 4. Three Consecutive Full E2E Runs (`retries: 0`)

- **Run 1/3:** `10 passed (39.1s)`
- **Run 2/3:** `10 passed (34.6s)`
- **Run 3/3:** `10 passed (37.1s)`

## 5. Quality Gates Summary

| Suite | Result |
| --- | --- |
| Backend (`./mvnw -B clean verify org.pitest:pitest-maven:mutationCoverage`, Phase 6) | `157/157` tests passed; JaCoCo line `97.66%` (`2132/2183`), branch `90.74%` (`686/756`); PIT `89%` (`202/227`) |
| Frontend (`npm run typecheck && npm run test:coverage && npm run build`, Phase 6) | `25/25` files, `140/140` tests passed; Stmts `95.29%`, Branches `90.07%`, Funcs `96.54%`, Lines `95.51%`; `vite build` OK |
| Sample apps (`./mvnw -B clean verify`, after `[hidden]` fix) | `5/5` modules `BUILD SUCCESS` (`27.005 s`), `26/26` tests passed, zero unsafe HTML sinks |

## 6. Bugs Found and Fixed During Phase 7

1. **Support sample app showed Amount/Currency fields** (`sample-apps/producer-core/src/main/resources/static/styles.css`): `.field { display: flex; }` overrode the browser's `[hidden]` attribute, keeping Amount/Currency visible on Support (`showAmountFields: false`). Fixed by adding `[hidden] { display: none !important; }` and asserting hidden/visible fields in `full-az.spec.ts`. Rebuilt `sample-apps` and verified in new `sample-support-1440.png`.
2. **E2E readiness polls broke once `eventripple_e2e` grew past 50–100 rows** (`history-filters.spec.ts`, `shortcuts.spec.ts`, `event-detail.spec.ts`): polls queried unfiltered `/api/feed?limit=100` or `limit=50`, causing older/midday rows to fall off page 1 by Run 3. Fixed by filtering readiness polls by `source`/`type` and using current time in `shortcuts.spec.ts` and `event-detail.spec.ts`.
3. **E2E test selectors** (`failed-events.spec.ts`, `slack-deliveries.spec.ts`, `full-az.spec.ts`): after sign-out on `/failed` or `/deliveries`, signing back in keeps the current route; `RuleEditorPage` uses `"Create rule"` (not `"Save rule"`); `FeedRow` mobile/desktop `SourceBadge` required `.filter({ visible: true })`; added `animations: "disabled"` for deterministic `360px` screenshots.

## 7. Not Tested / Outside Scope

- Real Slack webhook delivery (only `mock` mode and WireMock tested).
- Multi-instance Nginx Compose smoke test was not re-run in Phase 7 (only single local E2E backend on `:8081`).
- Manual visual check of all 20 screenshots beyond sampled spot-checks (`live-feed-1440`, `sample-billing-1440`, `sample-crm-360`, `sample-support-1440`, `slack-deliveries-1440`, `failed-events-1440`, `failed-events-360`).
