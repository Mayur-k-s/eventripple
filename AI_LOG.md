# AI Log

## 1. 25 Dec — Project setup

- **Date and step:** 25 Dec, project setup
- **What was asked:** Configure `application.yml` and `dev`, `staging`, and `prod` profiles for EventRipple.
- **What the AI did wrong:** Put `useSSL=false` and `allowPublicKeyRetrieval=true` in the shared `application.yml`, so `staging` and `prod` inherited them.
- **How it was noticed:** Reviewing the list of unrequested choices.
- **What was changed:** Removed `useSSL=false` and `allowPublicKeyRetrieval=true` from `application.yml` and set them only in `application-dev.yml`.
- **What was learned:** Dev-only connection flags belong in the `dev` profile, not in the shared `application.yml`.

## 2. 25 Dec — Database schema

- **Date and step:** 25 Dec, database schema
- **What was asked:** Add a Testcontainers integration test asserting that an invalid `status` is rejected by the database `CHECK` constraint.
- **What the AI did wrong:** Expected `DataIntegrityViolationException`, whereas MySQL error `3819` reaches Spring as `UncategorizedSQLException`.
- **How it was noticed:** The test failed when running `./mvnw clean verify`.
- **What was changed:** Updated the test to assert `DataAccessException` and that the error message contains the constraint name.
- **What was learned:** MySQL error `3819` (SQL state `HY000`) is translated by Spring JDBC to `UncategorizedSQLException`, so checking `DataAccessException` with the constraint name matches the real behavior.

## 3. 25 Dec — Receive events (BigDecimal deserialization)

- **Date and step:** 25 Dec, receive events
- **What was asked:** Keep decimals in `data` exact using `BigDecimal` instead of `Double`.
- **What the AI did wrong:** Set `spring.jackson.deserialization.use-big-decimal-for-floats: true` in `application.yml`, which had no effect in Spring Boot 4 / Jackson 3.
- **How it was noticed:** The integration test asserting exact `BigDecimal` precision caught it when it failed.
- **What was changed:** Removed the property from `application.yml` and added `JacksonConfig.java` with a `JsonMapperBuilderCustomizer` enabling `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS`.
- **What was learned:** Verify Jackson 3 configuration behavior with a real test instead of relying on Spring Boot 3 property names.

## 4. 26 Dec — Outbox relay, RabbitMQ worker, and retries

- **Date and step:** 26 Dec, outbox relay, RabbitMQ worker, and retries
- **What was asked:** Plan the outbox relay, RabbitMQ consumer, and retry flow for Step 4.
- **What the AI did wrong:** The Step 4 plan used `INSERT IGNORE` for `feed_item`, which could hide data errors, and would have held relay row locks through a separate 5s confirm wait per message.
- **How it was noticed:** Caught during plan review before implementation.
- **What was changed:** Switched `feed_item` writes to a plain `INSERT` inside the locked `activity_event` transaction, and changed `OutboxRelay` to publish the batch first and wait for confirms with one shared 5s deadline.
- **What was learned:** Avoid `INSERT IGNORE` when application locking already guards idempotency, and use a single shared confirm deadline so relay row locks are not held per message.
