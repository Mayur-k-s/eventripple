# Frontend Status Report

- **Branch:** `ui-redesign` (branched from `main` `5656773`)
- **Source of truth:** current codebase (`frontend/`, `sample-apps/{billing-app,crm-app,support-app}/src/main/resources/static/`), updated against [docs/design.md](design.md) Section 10.

---

## 1. React dashboard — pages and routes

| Route | Page / file | What the user can do | Access | API calls | Status | Verification |
| --- | --- | --- | --- | --- | --- | --- |
| `/login` | `LoginPage` (`frontend/src/pages/LoginPage.tsx`) | Two-column sign-in screen (`"See what happened across billing, CRM and support."`, `"You'll be signed out after 1 hour."`); email/password validation, `401`/`429`/network error handling | Public | `POST /api/auth/login` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) |
| `/register` | `RegisterPage` (`frontend/src/pages/RegisterPage.tsx`) | Two-column registration screen; validates 8–72 UTF-8 byte password; always creates `USER` account | Public | `POST /api/auth/register` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) |
| `/` | Redirect (`frontend/src/App.tsx`) | Redirects to `/live` | Signed-in (`ADMIN`, `USER`) | — | Done | Unit tests |
| `/live` | `LiveFeedPage` (`frontend/src/pages/LiveFeedPage.tsx`) | Date heading + SSE connection status, summary sentence, **one single 220 px stacked hourly `ActivityChart`** (legend filter inside header, dynamic app list with unknown fallback, `?source=` URL filter, yesterday ticks, peak label, faded `"so far"` current hour, tooltip, `"Show as table"` toggle), feed rows grouped by local day with safe bolding + `#ffe79a` `Notable` highlight, `"Show N new events"`, `"Load earlier events"`, **admin-only `Needs attention` column** (failed events with inline `"Try again"` confirm, waiting/failed Slack deliveries), event detail drawer, keyboard shortcuts (`j`/`k`/`Enter`/`r`/`/`/`?`/`Esc`) | `ADMIN`, `USER` | `GET /api/feed`, `GET /api/feed/updates`, `GET /api/feed/stream`, `GET /api/feed/analytics?hours=72&offsetMinutes=...`, `GET /api/events/{id}`, admin: `GET /api/failed-events?status=FAILED`, `POST /api/failed-events/{id}/replay`, `GET /api/notifications?status=PENDING\|FAILED` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) + visual inspection |
| `/history` | `HistoryPage` (`frontend/src/pages/HistoryPage.tsx`) | Single-row filters above results (`Person`, `App`, `Event`, `From`, `To`, `Clear filters`; behind `"Filters"` button on phones), URL-synced filters, cursor paging, `FeedRow` results, drawer, keyboard shortcuts | `ADMIN`, `USER` | `GET /api/feed`, `GET /api/feed/facets`, `GET /api/events/{id}` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) + visual inspection |
| `/rules` | `RuleEditorPage` (`frontend/src/pages/RuleEditorPage.tsx`) | **Feed wording:** rule list on left, editor on right; large live preview above fields; variable buttons inserting at cursor; sample JSON under `"Change sample data"` disclosure; icon buttons with plain names; inline delete confirm, `409` conflict reload, unsaved-change guard; read-only for members | `ADMIN` (write), `USER` (read + preview) | `GET/POST/PUT/DELETE /api/feed-templates`, `POST /api/feed-templates/preview` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) + visual inspection |
| `/emit` | `EmitTestEventPage` (`frontend/src/pages/EmitTestEventPage.tsx`) | **Send a test:** pick App and Event first, then needed fields only (amount + currency for billing/won deals); Event ID, Actor ID, time, and raw JSON under `"Advanced"`; shows accepted status returned by API | `ADMIN` only | `POST /api/events/test` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) + visual inspection |
| `/failed` | `FailedEventsPage` (`frontend/src/pages/FailedEventsPage.tsx`) | Problem list with what happened, why, when, attempts, plain status (`Needs retry`, `Tried again`), inline `"Try again"` confirmation, non-retryable broken messages, status filter aligned inline with heading | `ADMIN` only | `GET /api/failed-events`, `POST /api/failed-events/{id}/replay` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) + visual inspection |
| `/deliveries` | `SlackDeliveriesPage` (`frontend/src/pages/SlackDeliveriesPage.tsx`) | Table (stacks on phones) with message, app, status in words (`Waiting`, `Sent`, `Failed`), attempts (`.table-num`), sent/next try, error, inline status filter, and paging | `ADMIN` only | `GET /api/notifications` | Done | Unit + `360px`/`1440px` screenshots (`0px` overflow) + visual inspection |

---

## 2. Shared parts

| Part | File(s) | What it implements | Status | Verification |
| --- | --- | --- | --- | --- |
| **Typography & tokens** | `frontend/src/main.tsx`, `frontend/src/styles/{tokens,global}.css` | Self-hosted `@fontsource/schibsted-grotesk@5.3.1` (400/500/600/700; Sora & DM Sans removed), flat palette, `6 px` controls, `4 px` bar tops, `44 px` touch targets, `.table-num` tabular figures strictly for table number columns | Done | Build + grep audit + screenshots |
| **Top-bar app shell** | `frontend/src/components/AppShell.{tsx,module.css}` | 64 px top bar with ripple mark + `EventRipple`, role-aware links, `3 px` blue active underline, user name/role + `Sign out`, `<900 px` slide-out menu drawer (Escape + backdrop close) | Done | Unit + `360px` drawer screenshot |
| **Hourly activity chart** | `frontend/src/components/ActivityChart.{tsx,module.css}` | Single 220 px stacked bar chart grouped by browser local day, legend filter buttons (`aria-pressed`), yesterday 2 px ink markers, peak label, tooltip on hover/focus/tap, faded current hour `"so far"`, `"Show as table"` toggle | Done | Unit + screenshots |
| **Labels & safe highlighting** | `frontend/src/lib/labels.ts` | `SESSION_ENDED_MESSAGE` (`"Your session has ended. Sign in again."`), friendly app/event/status/icon labels, safe word-boundary bolding for `subject` and money amounts (never `innerHTML`) | Done | Unit + grep audit |
| **API client & SSE** | `frontend/src/api/{client,sse,types}.ts` | Single REST/SSE module; `getFeedAnalytics` defaults to `hours=72` and sends `offsetMinutes = -new Date().getTimezoneOffset()` | Done | Unit |
| **Drawers & dialogs** | `EventDetailDrawer.{tsx,module.css}`, `ShortcutsDialog.{tsx,module.css}`, `FeedRow.{tsx,module.css}`, `SourceBadge.{tsx,module.css}` | Restyled drawer/dialog with friendly labels & role-scoped fields; `FeedRow` with app square, safe bold text, `#ffe79a` `Notable` highlight (flush-left on wrap at 360 px) | Done | Unit + screenshots |

---

## 3. Sample apps UI (3 separate plain HTML/CSS/JS products)

Moved out of `producer-core` into each app's own `src/main/resources/static/{index.html,styles.css,app.js}`. Zero build step, zero CDN, zero `innerHTML` (not even in comments). Shared backend auth, CSRF + single retry, `2 s` polling, and status wording (`PENDING` `"Waiting to send"`, `SENT` `"In EventRipple"`, `FAILED` `"Not accepted"` + `lastError`).

| App | Title & port | Palette & font | Layout & events | Status | Verification |
| --- | --- | --- | --- | --- | --- |
| **Billing** (`billing-app`) | **Billing desk** (`8091`) | Deep green `#0b4a35` header, `#0b6446` button, `#e9efec` page, system sans | Tabs `"Record a payment"` / `"Create an invoice"`, large amount, currency (`INR` default), customer, `"Recent entries"` (`payment.received`, `invoice.created`) | Done | `mvnw verify` + `node --check` + `360px`/`1440px` screenshots |
| **CRM** (`crm-app`) | **Sales pipeline** (`8092`) | White + violet `#5b2fb0`, `"Avenir Next", "Century Gothic", sans-serif` | Two columns (`"Customers added"`, `"Deals won"`), each with its own add form at top (`customer.added` without amount, `deal.won` with value) | Done | `mvnw verify` + `node --check` + `360px`/`1440px` screenshots |
| **Support** (`support-app`) | **Help desk** (`8093`) | Warm white `#fffdf9` + rust `#9a4a0c`, `Verdana, "Segoe UI", sans-serif` | `"Open a ticket"` bar, open tickets (newest record is `ticket.opened`) with `"Close ticket"`, then closed tickets; no amount fields (`ticket.opened`, `ticket.closed`) | Done | `mvnw verify` + `node --check` + `360px`/`1440px` screenshots |

---

## 4. Verification summary (`ui-redesign`)

- **Frontend (`frontend/`):** `npm run typecheck && npm run test:coverage && npm run build` passed — `27/27` files, `149/149` tests; **Stmts `95.25%`**, **Branches `90.02%`**, **Funcs `95.51%`**, **Lines `95.45%`** (all `>= 90%`); Vite build green (`329ms` after visual polish fixes).
- **Backend (`backend/`):** `offsetMinutes` (`-840..840`, default `0`) added to `GET /api/feed/analytics`; `./mvnw -B verify org.pitest:pitest-maven:mutationCoverage` passed (`167/167` tests, JaCoCo **`98.20%` line / `91.54%` branch**, PIT **`85%`** mutation coverage, `243/286` killed).
- **Sample apps (`sample-apps/`):** `./mvnw -B clean verify` passed (`5/5` modules, `28/28` tests); `node --check` OK; zero `innerHTML` matches.
- **Screenshots:** All 25 screenshots (`360px` and `1440px`) across every dashboard page, event detail drawer, mobile menu, and all 3 sample apps captured via Playwright with mocked API responses — **`0px` horizontal overflow** everywhere and visually inspected.
- **Live Playwright E2E (`npm run test:e2e`):** Updated all 8 specs in `frontend/e2e/` for the new labels/layouts, but **NOT run** against `eventripple_e2e` because the user's dev backend was actively running on port `8081` (leaving it untouched).
