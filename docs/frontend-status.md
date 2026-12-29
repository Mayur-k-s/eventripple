# Frontend Status Report

- **Branch:** `ci-coverage-docs`
- **Based on commit:** `3712c48` (`test(e2e): complete A-Z verification and test report`)
- **Source of truth:** current codebase (`frontend/`, `sample-apps/producer-core/src/main/resources/static/`), verified against [docs/design.md](design.md) and [docs/test-report.md](test-report.md).

---

## 1. React dashboard — pages and routes

| Route | Page / file | What the user can do | Access | API calls | Status | Verification |
| --- | --- | --- | --- | --- | --- | --- |
| *(unauthenticated)* | `TokenGatePage` (`frontend/src/pages/TokenGatePage.tsx`) | Paste HS256 JWT; validates format, `exp`, and rejects `SERVICE`-only tokens; stores in `sessionStorage`; verifies against backend before entering app | Public (no session) | `GET /api/feed?limit=1` (via `AuthContext.signIn`) | Done | Unit + E2E (`full-az.spec.ts`) + `360px`/`1440px` screenshots |
| `/` | Redirect (`frontend/src/App.tsx`) | Redirects to `/live` | Signed-in (`ADMIN`, `USER`) | — | Done | Unit + E2E |
| `/live` | `LiveFeedPage` (`frontend/src/pages/LiveFeedPage.tsx`) | View newest feed items grouped by local day with `Notable` marker, semantic source badges & event-type icons, SSE live status, `Show N new events`, `Load older`, reconnect catch-up, **hourly 24h analytics strip**, **event detail drawer**, **keyboard shortcuts** (`j`/`k`/`Enter`/`r`/`/`/`?`/`Esc`), loading/empty/error/disconnected states | `ADMIN`, `USER` | `GET /api/feed`, `GET /api/feed/updates`, `GET /api/feed/stream`, `GET /api/feed/analytics?hours=24`, `GET /api/events/{id}` | Done | Unit + E2E (`live-feed`, `analytics`, `event-detail`, `shortcuts`, `full-az`) + screenshots |
| `/history` | `HistoryPage` (`frontend/src/pages/HistoryPage.tsx`) | Filter by Person (`actorId` or `actor`, never both), Source, Type, From/To local dates (exclusive next-day `to`), Clear filters, URL-synced filters, stale-response guard, `Load older`, **event detail drawer**, **keyboard shortcuts**, responsive panel/toggle, loading/empty/no-matches/error/facets-failed states | `ADMIN`, `USER` | `GET /api/feed`, `GET /api/feed/facets`, `GET /api/events/{id}` | Done | Unit + E2E (`history-filters`, `shortcuts`, `full-az`) + screenshots |
| `/rules` | `RuleEditorPage` (`frontend/src/pages/RuleEditorPage.tsx`) | List rules; live debounced draft preview with editable sample data; **Admin:** create (`Create rule`), edit (`Save changes`), revert, inline delete confirm, stale-version `409` reload, unsaved-change guard (`useBlocker` + `beforeunload`); **Member:** read-only with notice | `ADMIN` (write), `USER` (read + preview) | `GET/POST/PUT/DELETE /api/feed-templates`, `POST /api/feed-templates/preview` | Done | Unit + E2E (`full-az.spec.ts`) + screenshots |
| `/emit` | `EmitTestEventPage` (`frontend/src/pages/EmitTestEventPage.tsx`) | Prefilled `payment.received` form with JSON `data` editor; sends test event; disables Send after success until `New event`; `Send again` resends exact original payload (omits `id` when blank); network-error retry keeps `id` & `occurredAt`; shows field & unmatched `400`, `401`, `403`, `413` errors | `ADMIN` only (`AdminOnlyRoute`) | `POST /api/events/test` | Done | Unit + E2E (`full-az.spec.ts`) + screenshots |
| `/failed` | `FailedEventsPage` (`frontend/src/pages/FailedEventsPage.tsx`) | Status filter (`FAILED`/`REPLAYED`), pagination, reason, nullable `attempts`, source badge, broken-message guard (`eventId === null`), inline replay confirmation, success & `401`/`403`/`409`/network error messages | `ADMIN` only (`AdminOnlyRoute`) | `GET /api/failed-events`, `POST /api/failed-events/{id}/replay` | Done | Unit + E2E (`failed-events.spec.ts`, `full-az.spec.ts`) + screenshots |
| `/deliveries` | `SlackDeliveriesPage` (`frontend/src/pages/SlackDeliveriesPage.tsx`) | Status filter (`PENDING`/`SENT`/`FAILED`), pagination, status icon+text, `attempts`, `lastError`, `sentAt`/`nextAttemptAt`, source badge & event-type icon, loading/empty/error states | `ADMIN` only (`AdminOnlyRoute`) | `GET /api/notifications` | Done | Unit + E2E (`slack-deliveries.spec.ts`, `full-az.spec.ts`) + screenshots |
| `*` | Redirect (`frontend/src/App.tsx`) | Redirects unknown routes to `/live` | Signed-in | — | Done | Unit tests |

---

## 2. Shared parts

| Part | File(s) | What it implements | Status | Verification |
| --- | --- | --- | --- | --- |
| **Auth & JWT parsing** | `frontend/src/auth/{token.ts,AuthContext.tsx}` | Parses base64url JWT, checks `exp`, normalizes `roles`/`role`, maps `ADMIN`/`USER`, rejects `SERVICE`-only tokens, persists in `sessionStorage` (`eventripple.jwt`), auto signs out at expiry | Done | Unit + E2E |
| **Navigation & layout shell** | `frontend/src/components/AppShell.tsx` | Role-aware navy rail (`6` links for `ADMIN`, `3` for `USER`), subject/role footer, `Sign out`, mobile top bar + slide-out drawer with backdrop and `Escape` close | Done | Unit + E2E + screenshots |
| **UI components** | `frontend/src/components/{Button,Input,FeedRow,SourceBadge,EventDetailDrawer,ShortcutsDialog,AnalyticsStrip,StatePanel,Icon}.tsx` | Buttons, inputs/selects/textareas, interactive `FeedRow` with notable bar + `SourceBadge` (green billing / violet crm / amber support / neutral unknown, always icon+text), `EventDetailDrawer` (role-aware sensitive fields enforced by backend), `ShortcutsDialog`, `AnalyticsStrip`, `StatePanel`, `FeedItemIcon` (`eventType` fallback) | Done | Unit + E2E + screenshots |
| **Keyboard shortcuts hook** | `frontend/src/hooks/useFeedShortcuts.ts` | `j`/`k`, `Enter`, `r`, `/`, `?`, `Escape`; ignores editable controls (`input`/`textarea`/`select`/`contentEditable`) and `Ctrl`/`Meta`/`Alt` | Done | Unit + E2E |
| **API client & SSE** | `frontend/src/api/{client.ts,sse.ts,types.ts}` | Single module for all REST/SSE calls (`Authorization: Bearer` header only); incremental `fetch()` SSE parser with exponential reconnect & watermark catch-up via `/api/feed/updates` | Done | Unit + E2E |
| **Formatting & filter utils** | `frontend/src/lib/{format,feedDetails,historyFilters}.ts` | Local time & day-heading grouping + midnight timer; word-boundary detail deduplication; URL filter parsing, `actorId`/`actor` exclusivity, exclusive next-day `to`, `from > to` validation | Done | Unit + E2E |
| **Styling & fonts** | `frontend/src/main.tsx`, `frontend/src/styles/{tokens,global}.css` | Self-hosted `@fontsource/sora` and `@fontsource/dm-sans`; CSS custom properties incl. WCAG AA source role tokens | Done | Unit + build + screenshots |

---

## 3. Sample apps UI (`sample-apps/`)

One shared plain HTML/CSS/JS page (`sample-apps/producer-core/src/main/resources/static/{index.html,styles.css,app.js}` — no React, Vite, or npm) served directly by each Spring Boot app. Uses `document.createElement`/`createElementNS` and `textContent` only (zero unsafe HTML sinks), `data-source` accents matching the dashboard, source badge, safe inline SVG icons per event type, and `[hidden] { display: none !important; }` (fixed in Phase 7 so Support hides Amount/Currency).

| App | Port | Buttons / events sent | Default actor & fields | Status | Verification |
| --- | --- | --- | --- | --- | --- |
| **Billing** (`billing-app`) | `8091` | `Create invoice` (`invoice.created`), `Record payment` (`payment.received`, notable) | `Asha`; Subject, Actor, Amount, Currency | Done | Maven + E2E click-through + outage test + screenshots |
| **CRM** (`crm-app`) | `8092` | `Add customer` (`customer.added`), `Mark deal won` (`deal.won`, notable) | `Rohan`; Subject, Actor, Amount, Currency | Done | Maven + E2E click-through + outage test + screenshots |
| **Support** (`support-app`) | `8093` | `Open ticket` (`ticket.opened`), `Close ticket` (`ticket.closed`) | `Neha`; Subject, Actor (Amount/Currency hidden) | Done | Maven + E2E click-through + outage test + screenshots |

---

## 4. Testing summary

- **Unit tests & coverage (`cd frontend && npm run test:coverage`, Phase 6):** `25/25` test files, `140/140` tests passed; Stmts **`95.29%`**, Branches **`90.07%`**, Funcs **`96.54%`**, Lines **`95.51%`** (threshold `>= 90%` on all 4; excludes only `**/*.test.{ts,tsx}`, `src/test/**`, `**/*.d.ts`).
- **Playwright browser E2E (`frontend/e2e/`, Phase 7 against isolated `_e2e` DBs, `retries: 0`):** 3 consecutive green runs across all 8 specs (`10` tests each: `39.1s`, `34.6s`, `37.1s`).
- **Sample apps (`sample-apps/`):** `5/5` modules `BUILD SUCCESS` (`26/26` tests), `node --check app.js` OK, zero unsafe HTML sinks.
- **Screenshots:** 20 PNGs captured under `frontend/test-results/screenshots/` (`360px` & `1440px`), zero horizontal overflow on all pages; spot-checked 7 (`live-feed-1440`, `sample-billing-1440`, `sample-crm-360`, `sample-support-1440`, `slack-deliveries-1440`, `failed-events-1440`, `failed-events-360`).

---

## 5. Status vs `docs/design.md` requirements

| Item from `docs/design.md` | Current state | Status | Reference |
| --- | --- | --- | --- |
| Four required screens (Live feed, Rule editor, Emit event, History) | All 4 built, responsive, tested end-to-end | Done | `frontend/src/pages/{LiveFeed,RuleEditor,EmitTestEvent,History}Page.tsx` |
| Event detail drawer (extra #1) | Built (`GET /api/events/{id}`, role-scoped fields in backend) | Done | `frontend/src/components/EventDetailDrawer.tsx` |
| Failed events screen with Replay (extra #2) | Built (`/failed`, admin only, nullable `attempts`, inline confirm) | Done | `frontend/src/pages/FailedEventsPage.tsx` |
| Shareable filter links (extra #3) | Synced in URL query params | Done | `frontend/src/lib/historyFilters.ts` |
| Slack delivery log screen (extra #4) | Built (`/deliveries`, admin only, status filter & pagination) | Done | `frontend/src/pages/SlackDeliveriesPage.tsx` |
| Keyboard shortcuts for feed (extra #5) | Built (`j`, `k`, `Enter`, `r`, `/`, `?`, `Escape`) | Done | `frontend/src/hooks/useFeedShortcuts.ts` |
| Analytics strip (extra #6) | Built (Option B — direct indexed query, no rollup table; benchmarked on `1M+` rows) | Done | `frontend/src/components/AnalyticsStrip.tsx` |
| Real Slack webhook delivery | Tested with `mock` mode and WireMock only | Partial | `SlackNotificationIntegrationTest.java` |
| Sample apps in Docker Compose / Jenkins | Shared static UI served by each app JAR; Compose/Dockerfile pending | Partial | `sample-apps/`, `docker-compose.yml` |
