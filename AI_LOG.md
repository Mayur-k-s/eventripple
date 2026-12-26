# AI log

Mistakes the AI made while building EventRipple, how each was caught, and what was changed.
Design decisions are recorded separately in `docs/design.md`.

## 1. Database encryption was turned off in every environment

- **Date and step:** 25 Dec, project setup
- **What I asked for:** A Spring Boot skeleton with `dev`, `staging` and `prod` profiles.
- **What the AI did wrong:** It put `useSSL=false` and `allowPublicKeyRetrieval=true` in the shared `application.yml`, so `staging` and `prod` used them too.
- **Why it mattered:** The database connection would be unencrypted, and someone between the app and the database could capture the password.
- **How I noticed:** I reviewed the agent's list of choices that I had not asked for.
- **What I changed:** Moved both settings to `application-dev.yml`.
- **What I learned:** Check which profiles a setting applies to. Shortcuts for local work must stay in `dev`.

## 2. A schema test expected the wrong exception

- **Date and step:** 25 Dec, database schema
- **What I asked for:** A test proving the database rejects an invalid `status`.
- **What the AI did wrong:** The test expected `DataIntegrityViolationException`. Spring reports this MySQL CHECK error (3819) as `UncategorizedSQLException`.
- **Why it mattered:** The test failed although the database rule worked. Java code that catches only the expected exception would also miss this error.
- **How I noticed:** `./mvnw clean verify` failed.
- **What I changed:** The test now expects the broader `DataAccessException` and checks that the message names the constraint.
- **What I learned:** Confirm how a database error reaches Spring with a real database, not by assumption.

## 3. A setting for exact decimals did nothing

- **Date and step:** 25 Dec, receiving events
- **What I asked for:** Keep decimal values in `data` exact, because it holds money amounts.
- **What the AI did wrong:** It added `spring.jackson.deserialization.use-big-decimal-for-floats` to `application.yml`. The property had no effect with Spring Boot 4 and Jackson 3.
- **Why it mattered:** Amounts would be read as `Double`, which can lose precision, while the configuration looked correct.
- **How I noticed:** An integration test checking the exact value failed.
- **What I changed:** Removed the property and enabled `USE_BIG_DECIMAL_FOR_FLOATS` in `JacksonConfig.java`.
- **What I learned:** A setting is not proven until a test shows its effect.
- **Remaining limit:** MySQL JSON keeps only about 15 significant digits for decimals.

## 4. Two weaknesses in the queue processing plan

- **Date and step:** 26 Dec, outbox relay and RabbitMQ worker
- **What I asked for:** A plan for the outbox relay, the worker and retries.
- **What the AI did wrong:**
  - It planned `INSERT IGNORE` for `feed_item`.
  - It planned to wait up to 5 seconds for each message's confirmation while the relay held its row locks.
- **Why it mattered:** `INSERT IGNORE` can hide bad or shortened data. With 100 messages in a batch, waiting one at a time could hold locks for several minutes.
- **How I noticed:** Reviewing the plan before any code was written.
- **What I changed:** A plain `INSERT`, with repeats prevented by locking the event and checking its status. The relay now publishes the whole batch and then waits, with one shared 5 second limit.
- **What I learned:** Review the plan for how it behaves when something is slow or wrong, not only when everything works.

## 5. The database viewer could not work inside Docker

- **Date and step:** 25 Dec, database viewer
- **What I asked for:** Prisma Studio starting with the other containers.
- **What the AI did wrong:** The first plan only published the container's port, although Studio listens on `127.0.0.1` inside the container. The suggested port forwarder then failed too: Studio's `/bff` requests returned `403` because the browser's origin did not match Studio's own address.
- **Why it mattered:** The page loaded, but it could not show any data.
- **How I noticed:** The first problem at plan review; the second when the agent tested the requests and stopped.
- **What I changed:** Removed the `db-viewer` service and run Prisma Studio directly on my machine. Its security check was not disabled.
- **What I learned:** A page returning `200` does not mean the tool works. Check that real data loads.

---

# Design changes (26 Dec)

These are my design decisions, not AI mistakes. I compared my design with an updated one and took only its better parts, because switching completely would have meant redoing working, tested code.

## Added (planned, not built yet)

| Change | Before | Why | What gets better | Cost |
|---|---|---|---|---|
| Live updates by SSE with RabbitMQ fanout | Browser asks every few seconds | Polling makes requests even when nothing is new | New lines appear almost at once, on every app instance | Reconnect handling and more testing |
| Three sample apps (billing, CRM, support), each with its own outbox | No sender apps | Show real services sending events | The demo shows resending and recovery end to end | The largest amount of extra work |
| Failed-event table with replay | Status `FAILED` and a dead-letter queue | A queue is hard to search | Failures can be seen with a reason and sent again | A new table, APIs and screen |
| Event id in logs, plus metrics | Health check only | Problems are hard to trace | One event can be followed, and a growing backlog spotted | Small |
| Quorum queues and delivery limit | Classic durable queues | Safer queues in production | Messages survive a broker failure in a cluster, and crash loops stop | Queues must be recreated; little benefit on one local broker |

## Kept

| Kept | Instead of | Why |
|---|---|---|
| MySQL | PostgreSQL | My chosen database, already built and tested |
| Monthly partitions on `feed_item` | Partitioning later | Part of my requirements |
| Save first, then queue through an outbox | Queue first | Events are still accepted when RabbitMQ is down |
| `actor_id` | Name only | Two people can share a name |
| Optional event `id` | Required `id` | Senders without one can still send |
| Feature packages | Layer packages | A change stays in one place |

## Earlier decisions

- Editing a template does not rewrite old feed lines, because the feed is history.
- Processing gets 4 attempts, with waits of 5 seconds, 30 seconds and 2 minutes, then `FAILED`.
- Relays lock rows with `FOR UPDATE SKIP LOCKED`, so two instances take different rows.
- The feed uses cursor paging on `(occurred_at, id)`, so pages do not shift as events arrive.
- The backend is finished before React.

## Build order

Required features first, then SSE, the sample apps and replay.