# EventRipple — Questions & Answers

Quick Q&A notes from reviewing the live Docker Compose stack, Nginx reverse proxy, and dashboard features.

---

## 1. What are the two backend replicas (`app1` and `app2`)?

They are **two identical copies (`app1` and `app2`) of the EventRipple Spring Boot backend** running side-by-side in Docker Compose behind **Nginx** (`http://127.0.0.1:8088`).

```text
Browser / Sample Apps
         │
         ▼
   Nginx (:8088)  ── load balances requests across both ──┐
                                                           ├──► app1 (backend copy 1)
                                                           └──► app2 (backend copy 2)
                                                                    │
                                                          Both share the same:
                                                           MySQL + RabbitMQ
```

**Why we run two of them:**
1. **High availability & scaling:** if one copy crashes or is restarting during a deploy, Nginx routes traffic to the other so users don't see downtime.
2. **Proves the backend is safe to scale horizontally:**
   - **No duplicate events:** both share the same MySQL unique key and row lock on `activity_event`.
   - **No double outbox publishing:** the outbox relay uses `SKIP LOCKED`, so `app1` and `app2` never pick up the same row at the same time.
   - **No double Slack messages:** the notification sender uses the same locking pattern.
   - **Live updates reach everyone:** SSE live feed updates are broadcast over RabbitMQ fanout so a user connected to `app1` still receives an event ingested by `app2`.

---

## 2. We use Nginx, right? So shouldn't the backend URL stay hidden? How does it work?

**Yes — in Docker Compose, the browser never sees `app1` or `app2` at all.**

1. **`app1` and `app2` have NO published ports** in `docker-compose.yml`. They only exist on Docker's private internal network (`http://app1:8080` and `http://app2:8080`). Your laptop/browser cannot reach them directly.
2. **Only Nginx exposes a port (`127.0.0.1:8088`)** and serves everything under that single address:
   - `/` (and `/live`, `/history`, etc.) → serves the built React static files (`index.html`).
   - `/api/...` → Nginx **forwards internally** to `http://eventripple_backend` (`app1:8080` or `app2:8080`) and returns the response as if it came from `127.0.0.1:8088`.
   - `/api/feed/stream` → same reverse proxy, with `proxy_buffering off` so live SSE updates arrive immediately.
   - `/actuator/...` → forwarded internally for health checks.
3. **In DevTools → Network**, every call only shows:
   ```text
   http://127.0.0.1:8088/api/feed
   http://127.0.0.1:8088/api/feed/stream
   ```
   Because the dashboard and API share the same origin (`127.0.0.1:8088`), no CORS preflight is needed.

*(The only place you see a separate backend URL is the **cloud deployment** — `https://eventripple.vercel.app` calling `https://eventripple-backend.onrender.com` — because Vercel and Render are two separate free hosts with no shared Nginx proxy in front of them, so the React app uses `VITE_API_BASE_URL` directly.)*

---

## 3. Where can I see the Docker private internal network?

Docker creates one private bridge network per Compose project — for the running demo stack it's called **`eventripple-demo_default`** (`172.25.0.0/16`).

### Live containers on `eventripple-demo_default`
| Container | Internal IP | Exposed on laptop? |
| --- | --- | --- |
| `eventripple-demo-nginx-1` | `172.25.0.6` | Yes (`127.0.0.1:8088->80/tcp`) |
| `eventripple-demo-app1-1` | `172.25.0.5` | **No** (`8080/tcp` internal only) |
| `eventripple-demo-app2-1` | `172.25.0.4` | **No** (`8080/tcp` internal only) |
| `eventripple-demo-mysql-1` | `172.25.0.3` | Yes (`127.0.0.1:3310->3306/tcp`) |
| `eventripple-demo-rabbitmq-1` | `172.25.0.2` | Yes (`127.0.0.1:5674->5672/tcp`, `127.0.0.1:15674->15672/tcp`) |
| `eventripple-demo-billing-app-1` | `172.25.0.7` | Yes (`127.0.0.1:8091->8091/tcp`) |
| `eventripple-demo-crm-app-1` | `172.25.0.8` | Yes (`127.0.0.1:8092->8092/tcp`) |
| `eventripple-demo-support-app-1` | `172.25.0.9` | Yes (`127.0.0.1:8093->8093/tcp`) |

### Commands to inspect it yourself (no `#` comments for interactive `zsh`)

```bash
docker network inspect eventripple-demo_default
```

```bash
docker ps --filter "label=com.docker.compose.project=eventripple-demo" --format "table {{.Names}}\t{{.Ports}}"
```

```bash
docker logs -f eventripple-demo-nginx-1
```

*(Press `Ctrl+C` to stop following the Nginx logs.)*

### What the live proof showed
- `eventripple-demo-nginx-1` publishes `127.0.0.1:8088->80/tcp`, while `app1-1` and `app2-1` only show `8080/tcp` (no host port exposed).
- React static files show `upstream=-` (served directly by Nginx):
  ```text
  172.25.0.1 "GET /rules HTTP/1.1" status=200 upstream=- rt=0.000
  172.25.0.1 "GET /assets/index-B716mpOV.js HTTP/1.1" status=200 upstream=- rt=0.000
  ```
- API calls alternate round-robin between both private backend containers:
  ```text
  172.25.0.1 "GET /api/feed-templates?page=0&size=50 HTTP/1.1" status=200 upstream=172.25.0.5:8080 rt=0.410
  172.25.0.1 "POST /api/feed-templates/preview HTTP/1.1" status=200 upstream=172.25.0.4:8080 rt=0.218
  ```

In **Docker Desktop**, open **Containers → `eventripple-demo` → `nginx-1` → Logs** to see the same live upstream switching, or click **Inspect** on `app1-1` / `app2-1` to view `NetworkSettings.Networks.eventripple-demo_default`.

### How to read the `docker network inspect` JSON (plain English)

Think of the JSON output as the **address book of a private office building** inside your laptop. Out of all those lines, **only 3 things matter:**

1. **`"Subnet": "172.25.0.0/16"` — the private building:**
   Every container in `eventripple-demo` lives inside `172.25.0.x`. Those addresses only exist inside Docker — nothing on the internet or another Wi-Fi device can reach them directly.
2. **`"Containers"` — the room number of each service:**
   Docker lets containers talk to each other by name using these private room numbers:
   - `nginx` → **`172.25.0.6`** (the **front desk** — the only one with a door to your browser at `127.0.0.1:8088`)
   - `app1` → **`172.25.0.5`** (backend copy 1 — **no door to your laptop**)
   - `app2` → **`172.25.0.4`** (backend copy 2 — **no door to your laptop**)
   - `mysql` → **`172.25.0.3`** (database)
   - `rabbitmq` → **`172.25.0.2`** (message queue)
   - `billing-app` → **`172.25.0.7`**, `crm-app` → **`172.25.0.8`**, `support-app` → **`172.25.0.9`**
3. **Everything else can be ignored:**
   `Id`, `EndpointID`, `MacAddress`, `config-hash`, and `IPsInUse` are just Docker's internal bookkeeping IDs (like serial numbers).

When your browser opens a page on `127.0.0.1:8088`, it hits the **front desk (`nginx`)**, and Nginx quietly forwards `/api/...` inside that private network to `172.25.0.5:8080` (`app1`) and `172.25.0.4:8080` (`app2`).

---

## 4. What is the "Send a test" page in the admin login?

**Send a test** (`/emit`) is an **admin-only simulator page** (`frontend/src/pages/EmitTestEventPage.tsx`) that lets you send a fake event straight into EventRipple without opening Billing desk, Sales pipeline, or Help desk.

- **Good for:** testing a **Feed wording** rule, checking real-time **SSE updates** (`"Show 1 new event"`), testing **Slack deliveries**, and testing **duplicate/idempotency handling** (by reusing the same Event ID under **Advanced**).
- **Controls:** **App** and **Event** dropdowns, only the needed fields (Subject/Ticket ID, Person, plus Amount & Currency for billing/won-deal events), and an **Advanced** disclosure (Event ID, Actor ID, Occurred at timestamp, raw JSON toggle).
- **API call:** `POST /api/events/test` (members get `403` and don't see the link).

---

## 5. Why did the event detail drawer previously show `Attempts: 0` on a processed event?

In the backend (`EventAttemptService.java:43`), `activity_event.attempts` only increments when event processing **fails and retries** — so `0` means it succeeded on the **first try with zero retries**.

The label in `EventDetailDrawer.tsx` was renamed to **`Retries`** (while **Slack delivery** keeps **`Attempts`**, which increments to `1` on the first send).

---

## 6. Why did sample-app events stay stuck on `"Waiting to send"` and show `"No amount"` earlier?

1. **Stuck on `"Waiting to send"`:** the saved `BILLING_SERVICE_TOKEN`, `CRM_SERVICE_TOKEN`, and `SUPPORT_SERVICE_TOKEN` values in `.env` had expired, causing `HTTP 401 from aggregator` in container logs. Rebuilding/restarting `eventripple-demo` with freshly minted 7-day tokens (`JWT_TTL_SECONDS=604800`) drained every queued event into the dashboard automatically.
2. **Shown as `"No amount"`:** Spring Boot's `RecordResponse.data` arrives as a JSON string, not a parsed object. Adding `parseRecordData()` in `billing-app` and `crm-app` fixed amounts (`₹12,00,000`, `₹25,00,000`, etc.) immediately.
3. **Fallback wording on old rows:** the 4 events sent before running `scripts/seed-sample-templates.mjs` on the fresh DB kept fallback text (`Mayur K S · payment.received · niha`); every event sent after seeding rendered with the full template sentence and `Notable` highlight.
