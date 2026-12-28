# EventRipple CI Guide

All CI configuration and shared check scripts live under `ci/`. Local Jenkins (`ci/Jenkinsfile`) and GitHub Actions (`.github/workflows/`) call the exact same scripts under `ci/scripts/` so rules are never duplicated.

## Directory layout

```text
ci/
├── README.md                  # This guide
├── Jenkinsfile                # Local Jenkins pipeline (11 stages)
├── docker-compose.ci.yml      # Local SonarQube + Jenkins stack (project name: eventripple)
├── jenkins.Dockerfile         # Pinned Jenkins + Docker CLI + Temurin 25.0.2 JDK
├── plugins.txt                # Minimal set of 6 Jenkins plugins
├── casc.yaml                  # JCasC SonarQube server config (http://sonarqube:9000)
├── flyway-checksums.sha256    # Frozen SHA-256 checksums for all 9 Flyway migrations
├── sonar-project.properties   # Standalone Sonar metadata
└── scripts/                   # 12 shared check scripts (1 per check)
```

`.github/workflows/` holds **only** the 6 GitHub Actions workflows: `pr-title.yml`, `commit-message.yml`, `backend-tests-coverage.yml`, `sample-apps-tests.yml`, `secret-scan.yml`, and `actionlint.yml`.

## Start / stop local CI (preserves existing data)

`ci/docker-compose.ci.yml` sets `name: eventripple` explicitly so moving it into `ci/` keeps the exact same Docker Compose project name and named volumes (`eventripple_jenkins-home`, `eventripple_sonar-data`, `eventripple_sonar-extensions`, `eventripple_sonar-logs`).

```bash
# Start SonarQube (http://127.0.0.1:9000) and Jenkins (http://127.0.0.1:8085)
docker compose -f ci/docker-compose.ci.yml up -d --build --wait

# Stop (keeps all volumes and data)
docker compose -f ci/docker-compose.ci.yml down
```

### Jenkins job Script Path
In Jenkins → **`eventripple` → Configure → Pipeline → Script Path**, set:

```text
ci/Jenkinsfile
```

*(Repository URL stays `/workspace/eventripple`, Branch Specifier stays `*/main`.)*

---

## Where to view reports & check results

| Check / Analysis | Direct Link | Local Path / How to Inspect |
|---|---|---|
| **SonarQube Dashboard** | http://127.0.0.1:9000/dashboard?id=eventripple-backend | Sign in at `http://127.0.0.1:9000` (local only). |
| **SonarQube Open Issues** | http://127.0.0.1:9000/project/issues?id=eventripple-backend&resolved=false | Filter by severity/type to inspect code lines. |
| **SonarQube Measures** | http://127.0.0.1:9000/component_measures?id=eventripple-backend | Coverage, duplication, complexity, and hotspots. |
| **PIT Mutation Report** | http://127.0.0.1:8085/job/eventripple/lastSuccessfulBuild/artifact/backend/target/pit-reports/index.html | Or run `./ci/scripts/run-pit.sh` locally, then open `backend/target/pit-reports/index.html`. Click any package/class to see red (survived) vs green (killed) lines. |
| **JaCoCo Coverage Report** | http://127.0.0.1:8085/job/eventripple/lastSuccessfulBuild/artifact/backend/target/site/jacoco/index.html | On GitHub: PR/run → **Summary → Artifacts → `backend-jacoco-report`**. Locally: `backend/target/site/jacoco/index.html`. |
| **Jenkins Pipeline & Stage View** | http://127.0.0.1:8085/job/eventripple/ | Click any build → **Console Output** (or click a stage box → **Log**) for Enforcer, Flyway, Gitleaks, Trivy, Docker Build, and Smoke Test output. |
| **Jenkins Latest Console Output** | http://127.0.0.1:8085/job/eventripple/lastBuild/console | Full log of Commit Message, Flyway, Gitleaks, Enforcer, Backend/Sample tests, PIT, SonarQube, Docker Build, Trivy, and Smoke Test. |
| **GitHub Actions (all runs)** | https://github.com/Mayur-k-s/eventripple/actions | Click a run to inspect **Validate PR title**, **Validate commit messages**, **Backend verify and JaCoCo gates**, **Sample apps verify**, **Gitleaks secret scan**, and **Lint GitHub Actions workflows**. |
| **GitHub Pull Requests (Checks tab)** | https://github.com/Mayur-k-s/eventripple/pulls | Open a PR → **Checks** tab to see all 6 checks side by side. |

*(Tip: `lastSuccessfulBuild` links always open the most recent green Jenkins build. If Jenkins asks to sign in first, log in and refresh the link.)*

### Quick note on viewing PIT analysis
In the PIT report, green lines mean a mutated line was caught (**killed**) by your tests; red/pink lines mean a mutation **survived** (tests passed even with changed behavior). Click **Package → Class** to jump straight to the surviving mutants and hover over a red line to see which mutation survived.

---

## Checks reference

| Check | What it does | Why | Tool & version | Where it runs | When | Pass condition | Script / workflow | Local command | How to fix a failure | Status |
|---|---|---|---|---|---|---|---|---|---|---|
| **PR title** | Validates PR title follows Conventional Commits (`feat`, `fix`, `refactor`, `test`, `docs`, `chore`, `build`, `ci`, `perf`) | Keeps squash-merge history and changelogs consistent | `amannn/action-semantic-pull-request@66e72920...` (`v6.1.4`) | GitHub Actions | PR (`opened`, `edited`, `synchronize`, `reopened`) | Matches allowed Conventional Commits type + non-empty subject | `.github/workflows/pr-title.yml` (Action only, no script) | N/A (edit PR title on GitHub) | Rename the PR title to e.g. `feat(feed): add filter` or `fix: handle null` | **Not yet run** (no PR pushed yet) |
| **Commit message** | Checks commit subject (`HEAD` on Jenkins; every non-merge commit in `base..head` on PRs) | Enforces clear, searchable history | POSIX `sh` + `git` + `grep -Eq` | Jenkins & GitHub Actions | Jenkins build; GitHub PR | Every checked subject matches `^(feat\|fix\|refactor\|test\|docs\|chore\|build\|ci\|perf)(\([a-z0-9-]+\))?: .+` | `ci/scripts/check-commit-message.sh` | `./ci/scripts/check-commit-message.sh` (or pass `<base> <head>`) | Amend/rebase the failing commit message (`git commit --amend`) | Passed (Jenkins `#6` & local range test) |
| **Flyway unchanged** | Compares SHA-256 of all 9 existing migration files against `ci/flyway-checksums.sha256` | Prevents editing already-applied migrations (which breaks Flyway checksums) | `sha256sum -c` | Jenkins | Jenkins build | All 9 files print `OK` | `ci/scripts/check-flyway.sh` | `./ci/scripts/check-flyway.sh` | Revert edits to existing `V*.sql`; put schema changes in a new migration file and append its hash | Passed (Jenkins `#6` & local) |
| **Secret scan** | Scans full Git commit history for leaked credentials/tokens with `--redact` | Stops accidental secret commits without printing secret values | `ghcr.io/gitleaks/gitleaks:v8.30.1` | Jenkins & GitHub Actions | Jenkins build; GitHub PR & push to `main` | Exit `0`, `no leaks found` | `ci/scripts/run-gitleaks.sh` | `./ci/scripts/run-gitleaks.sh local` | Rotate/revoke the leaked secret immediately, remove it from Git history, and store it only in env/secrets | Passed (Jenkins `#6` & local; GitHub not yet run) |
| **Version / Enforcer** | Checks Java `[25,26)`, Maven `[3.9,)`, and dependency convergence | Prevents JDK drift and conflicting transitive JARs | `maven-enforcer-plugin:3.7.0` | Jenkins (explicit) & GitHub Actions (via `clean verify`) | Jenkins build; GitHub PR & push to `main` | All rules pass on `backend` and `sample-apps` | `ci/scripts/check-versions.sh` | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./ci/scripts/check-versions.sh all` | Switch `JAVA_HOME` to Temurin 25 or align the conflicting Maven dependency version | Passed (`backend` in Jenkins `#6`; `sample-apps` passed locally) |
| **Backend tests & JaCoCo** | Runs Enforcer, unit tests, Testcontainers integration tests, ArchUnit, and JaCoCo coverage gate | Proves behavior, architecture boundaries, and test thoroughness | Spring Boot `4.2.1`, Maven Wrapper, Testcontainers `2.x`, ArchUnit `1.5.1`, JaCoCo `0.8.16` | Jenkins & GitHub Actions | Jenkins build; GitHub PR & push to `main` | `BUILD SUCCESS`, 0 failures/errors, **line ≥ 95%**, **branch ≥ 90%** | `ci/scripts/run-backend-tests.sh` | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./ci/scripts/run-backend-tests.sh` | Fix failing test/ArchUnit rule or add meaningful tests for uncovered lines/branches (never lower gates) | Passed (Jenkins `#6`: 149/149; GitHub not yet run) |
| **Sample apps tests** | Runs Enforcer, unit/integration tests, and ArchUnit across `producer-core`, `billing-app`, `crm-app`, `support-app` | Ensures producer apps keep compiling, obeying layers, and ignoring backend `.env` vars | Maven Wrapper, ArchUnit `1.5.1`, WireMock `3.13.3` | Jenkins & GitHub Actions | Jenkins build; GitHub PR & push to `main` | `BUILD SUCCESS`, 0 failures/errors across all 5 reactor modules | `ci/scripts/run-sample-apps-tests.sh` | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./ci/scripts/run-sample-apps-tests.sh` | Fix failing test or ArchUnit violation in `sample-apps/` | Passed (Jenkins `#6`: 20/20; GitHub not yet run) |
| **Mutation tests (PIT)** | Mutates bytecode in service classes and verifies unit tests catch the mutations | Verifies assertions actually test behavior, not just execute lines | `pitest-maven:1.31.1`, `pitest-junit5-plugin:1.2.3` | Jenkins | Jenkins build | Mutation score **≥ 85%** on configured service classes | `ci/scripts/run-pit.sh` | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./ci/scripts/run-pit.sh` | Inspect `backend/target/pit-reports/` and strengthen unit test assertions for surviving mutants | Passed (Jenkins `#6`: 189/207 = `91%`) |
| **SonarQube & Quality Gate** | Runs static analysis + imports JaCoCo XML; Jenkins waits for Quality Gate webhook | Catches bugs, vulnerabilities, hotspots, duplication, and regressions | `sonarqube:26.12.0.136340-community`, `sonar-maven-plugin:5.9.0.7382` | Jenkins (local only — not in GitHub Actions) | Jenkins build | `ANALYSIS SUCCESSFUL` and Quality Gate status `OK` | `ci/scripts/run-sonar.sh` | Set `SONAR_HOST_URL` & `SONAR_TOKEN`, then `./ci/scripts/run-sonar.sh` | Open `http://127.0.0.1:9000/dashboard?id=eventripple-backend` and fix the reported issue or review false positives with the team | Passed (Jenkins `#6`) |
| **Docker build** | Builds runtime image from `backend/Dockerfile` (pinned Temurin 25.0.2 JDK/JRE, Ubuntu 24.04, `apt-get upgrade`, non-root user) | Ensures the deployable container image compiles and packages cleanly | Docker `29.x`, `eclipse-temurin:25.0.2_10-jdk` / `25.0.2_10-jre` | Jenkins | Jenkins build | `docker build` exits `0` | `ci/scripts/run-docker-build.sh` | `./ci/scripts/run-docker-build.sh eventripple-backend:local` | Check Dockerfile layer error output; ensure pinned base images are reachable | Passed (Jenkins `#6`) |
| **Trivy image scan** | Scans the built backend image OS packages and `app.jar` for `HIGH` and `CRITICAL` CVEs (no ignore list) | Blocks shipping images with known serious vulnerabilities | `aquasec/trivy:0.77.0` | Jenkins | Jenkins build | Exit `0` (`0 HIGH`, `0 CRITICAL`) | `ci/scripts/run-trivy-image.sh` | `./ci/scripts/run-trivy-image.sh eventripple-backend:local` | Upgrade vulnerable OS packages or bump the affected pinned dependency/base image | Passed (Jenkins `#6`: `0` / `0`) |
| **Isolated smoke test** | Spins up ephemeral Docker network, `mysql:8.4.13.1`, `rabbitmq:4.4.2-management`, and built app with random creds (no host ports, no dev volumes); checks readiness & health, then deletes temp resources | Proves the packaged Docker image boots, migrates, connects to DB & RabbitMQ, and reports `UP` without touching dev data | Docker CLI + `curl` | Jenkins | Jenkins build | Both `/actuator/health/readiness` and `/actuator/health` return `"status":"UP"` | `ci/scripts/run-smoke-test.sh` | `./ci/scripts/run-smoke-test.sh eventripple-backend:local local` | Read the printed `docker logs` tail on timeout; verify env vars, Flyway, and health endpoints | Passed (Jenkins `#6`) |
| **Actionlint** | Lints all `.github/workflows/*.yml` files for YAML syntax, expressions, permissions, and runner issues | Catches broken GitHub Actions workflows before merge | `rhysd/actionlint:1.7.12` | GitHub Actions | PR (`opened`, `synchronize`, `reopened`) | Exit `0` (0 errors, 0 warnings) | `ci/scripts/run-actionlint.sh` | `./ci/scripts/run-actionlint.sh local` | Fix the workflow file/line reported by `actionlint` | Passed locally (`0` errors; GitHub not yet run) |

---

## Notes on unverified runs
- **GitHub Actions workflows** have been linted locally with `actionlint`, and shared scripts have been run locally, but none of the 6 workflows have executed on GitHub yet because commits have not been pushed.
- **Jenkins Build `#7`** using the new `ci/Jenkinsfile` and `ci/scripts/*` paths has **not yet run**.
- **Open SonarQube items (4):** `java:S4502` (`SecurityConfig.java:50`), `java:S2077` (`PartitionMaintenanceJob.java:89`, `OutboxRelay.java:141`), and `java:S9352` (`NotificationSender.java:39`) were verified in code as false positives but left unmarked in SonarQube awaiting approval.
