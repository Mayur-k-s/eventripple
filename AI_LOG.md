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
