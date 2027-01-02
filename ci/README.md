# EventRipple CI Guide

All CI configuration and shared check scripts live under `ci/`. There are **14 unique checks** total:
- **12** run in local Jenkins (`ci/Jenkinsfile`)
- **6** run in GitHub Actions (`.github/workflows/` — required at repo root by GitHub)
- **13** shared shell scripts live in `ci/scripts/` (PR title uses a GitHub Action directly)

Jenkins and GitHub Actions call the exact same scripts under `ci/scripts/` so check **logic** is never written twice.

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
└── scripts/                   # 13 shared check scripts (1 per check)
```

`.github/workflows/` holds **only** the 6 GitHub Actions workflows: `pr-title.yml`, `commit-message.yml`, `backend-tests-coverage.yml`, `sample-apps-tests.yml`, `secret-scan.yml`, and `actionlint.yml`.

## Checks by file

### `ci/Jenkinsfile` (12 checks across 11 check stages)
1. **Commit Message Format** → `ci/scripts/check-commit-message.sh` (`HEAD`)
2. **Unchanged Flyway Files** → `ci/scripts/check-flyway.sh`
3. **Gitleaks Secret Scan** → `ci/scripts/run-gitleaks.sh`
4. **Maven Enforcer** → `ci/scripts/check-versions.sh all` (`backend` + `sample-apps`)
5. **Tests & JaCoCo Gate** → `ci/scripts/run-backend-tests.sh` + `ci/scripts/run-sample-apps-tests.sh`
6. **Frontend Checks** → `ci/scripts/run-frontend-checks.sh` (`npm ci`, typecheck, `test:coverage` ≥ 90%, build in pinned `node:22.20.0-bookworm-slim`)
7. **PIT Mutation Tests** → `ci/scripts/run-pit.sh`
8. **SonarQube Analysis & Quality Gate** → `ci/scripts/run-sonar.sh` + `waitForQualityGate`
9. **Docker Build** → `ci/scripts/run-docker-build.sh`
10. **Trivy Image Scan** → `ci/scripts/run-trivy-image.sh`
11. **Isolated Smoke Test** → `ci/scripts/run-smoke-test.sh`

*(Note: stage #5 runs both backend and sample-apps checks, giving 12 distinct checks across 11 check stages plus Checkout/Post.)*

### `.github/workflows/` (6 workflow files)
| File | Check(s) run |
|---|---|
| `.github/workflows/pr-title.yml` | **PR title** (`amannn/action-semantic-pull-request@v6.1.4`) |
| `.github/workflows/commit-message.yml` | **Commit message** (`ci/scripts/check-commit-message.sh` across `base..head`) |
| `.github/workflows/backend-tests-coverage.yml` | **Backend tests & JaCoCo** (`ci/scripts/run-backend-tests.sh`, which also triggers **Maven Enforcer** and **ArchUnit**) |
| `.github/workflows/sample-apps-tests.yml` | **Sample apps tests** (`ci/scripts/run-sample-apps-tests.sh`, which also triggers **Maven Enforcer** and **ArchUnit**) |
| `.github/workflows/secret-scan.yml` | **Secret scan** (`ci/scripts/run-gitleaks.sh`) |
| `.github/workflows/actionlint.yml` | **Actionlint** (`ci/scripts/run-actionlint.sh`) |

### `ci/scripts/` (12 scripts — 1 per check)
| Script | Check | Called by |
|---|---|---|
| `check-commit-message.sh` | Commit message format | `ci/Jenkinsfile`, `.github/workflows/commit-message.yml` |
| `check-flyway.sh` | Flyway migration checksums unchanged | `ci/Jenkinsfile` |
| `check-versions.sh` | Maven Enforcer (`backend` & `sample-apps`) | `ci/Jenkinsfile` (manual/explicit) |
| `run-gitleaks.sh` | Gitleaks secret scan | `ci/Jenkinsfile`, `.github/workflows/secret-scan.yml` |
| `run-backend-tests.sh` | Backend verify (Enforcer, tests, ArchUnit, JaCoCo 95%/90%) | `ci/Jenkinsfile`, `.github/workflows/backend-tests-coverage.yml` |
| `run-sample-apps-tests.sh` | Sample apps verify (Enforcer, tests, ArchUnit) | `ci/Jenkinsfile`, `.github/workflows/sample-apps-tests.yml` |
| `run-frontend-checks.sh` | Frontend `npm ci`, typecheck, `test:coverage` (≥ 90%), and Vite build | `ci/Jenkinsfile` |
| `run-pit.sh` | PIT mutation tests (≥ 85% on services) | `ci/Jenkinsfile` |
| `run-sonar.sh` | SonarQube scan | `ci/Jenkinsfile` |
| `run-docker-build.sh` | Backend Docker image build | `ci/Jenkinsfile` |
| `run-trivy-image.sh` | Trivy container CVE scan | `ci/Jenkinsfile` |
| `run-smoke-test.sh` | Isolated ephemeral smoke test | `ci/Jenkinsfile` |
| `run-actionlint.sh` | Workflow YAML linting | `.github/workflows/actionlint.yml` |

### Built-in Maven checks (`pom.xml`)
- `backend/pom.xml`: `maven-enforcer-plugin:3.7.0`, `jacoco-maven-plugin:0.8.16` (≥ 95% line / ≥ 90% branch), `pitest-maven:1.31.1` (≥ 85%), `sonar-maven-plugin:5.9.0.7382`, ArchUnit `1.5.1`.
- `sample-apps/pom.xml`: `maven-enforcer-plugin:3.7.0`, ArchUnit `1.5.1` (in `producer-core`).

## Which checks are duplicated — and why

Only the **execution** is repeated (never the rule code — every shared check calls the same script in `ci/scripts/`):

| Duplicated check | Where it repeats | Why it is kept in both places |
|---|---|---|
| **Commit message** | Jenkins (`HEAD`) + GitHub PR (`base..head`) | GitHub blocks merging PRs with bad commit messages automatically; Jenkins protects direct local commits. |
| **Secret scan (Gitleaks)** | Jenkins + GitHub PR & `main` | Local Jenkins catches secrets before you push; GitHub enforces it on every PR and push to `main` even if Jenkins isn't running. |
| **Backend tests & JaCoCo** | Jenkins + GitHub PR & `main` | GitHub enforces tests + 95%/90% coverage as a required PR check; Jenkins needs the fresh `jacoco.xml` report right before SonarQube and archives it locally. |
| **Sample apps tests** | Jenkins + GitHub PR & `main` | GitHub blocks broken producer changes on PRs; Jenkins runs them as part of full local release verification. |
| **Maven Enforcer** | Standalone `check-versions.sh` in Jenkins **and** automatically during `clean verify` (Jenkins + GitHub) | `check-versions.sh` gives a fast 2-second fail-fast stage before tests start; Maven also binds `enforce` to the `validate` phase so local `./mvnw clean verify` always checks versions too. |
| **Backend Maven build (compile + package)** | `run-backend-tests.sh` **and** inside `backend/Dockerfile` (`run-docker-build.sh`) | Keeps `backend/Dockerfile` completely self-contained so `docker build backend` works standalone anywhere (AWS, local Compose, CI) without requiring a pre-built JAR on the host. |

**Not duplicated (run in one place only):**
- **GitHub only:** PR title, Actionlint.
- **Jenkins only:** Flyway unchanged, Frontend checks, PIT mutation tests, SonarQube & Quality Gate (local `127.0.0.1:9000` is unreachable from GitHub), Docker build, Trivy image scan, Isolated smoke test.
- **Manual only (not in Jenkins or GitHub Actions):** Playwright browser E2E (`frontend/e2e/`) — run against the isolated `eventripple_e2e` database using the steps in [README.md § 5. Browser E2E tests](../README.md#5-browser-e2e-tests-playwright-isolated-eventripple_e2e-database).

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

## Deployment branch & Jenkins role

- **Production deployment branch:** **`main`** (not a separate `release` branch, and no longer `feat/cloud-deploy`).
  - **Render (`render.yaml`):** sets `branch: main` and `autoDeployTrigger: checksPass`, so Render waits for GitHub's push-to-`main` checks (`Backend verify and JaCoCo gates`, `Sample apps verify`, `Gitleaks secret scan`) to pass before deploying.
  - **Vercel:** set **Production Branch** to **`main`** (only **after** `main` contains the live code).
- **Jenkins is a manual local check — NOT an automatic deployment gate.**
  - Because Jenkins (`http://127.0.0.1:8085`) and SonarQube (`http://127.0.0.1:9000`) run privately on your machine, neither Render nor Vercel waits for Jenkins before deploying `main`.
  - GitHub Actions currently does **not** run frontend tests (`typecheck`, Vitest coverage, Vite build, or Playwright) — those run in Jenkins (`Frontend Checks` stage) or locally.
- **Run Jenkins on a feature branch before merging into `main`:**
  1. Ensure SonarQube, Jenkins, and `smee` are running: `docker compose -f ci/docker-compose.ci.yml up -d --wait sonarqube jenkins smee`
  2. In Jenkins → **`eventripple` → Configure → Pipeline → Branch Specifier**, temporarily change `*/main` to `*/<your-branch>` (for example `*/ci/deploy-from-main`), save, and click **Build Now**.
  3. Confirm all 12 stages (including Frontend Checks, PIT, SonarQube Quality Gate, Trivy, and Smoke Test) pass on that exact commit SHA before merging the PR into `main`.
  4. Switch **Branch Specifier** back to `*/main` after merging.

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
| **Frontend checks** | Runs `npm ci`, `typecheck`, `test:coverage`, and Vite production build inside pinned Node container (no browser E2E) | Catches TypeScript, UI unit test, coverage, lockfile, and build breaks even though Jenkins has no Node installed | `node:22.20.0-bookworm-slim`, TypeScript `7.0.2`, Vitest `5.1.2`, `@vitest/coverage-v8@5.1.2`, Vite `8.4.2` | Jenkins | Jenkins build | Exit `0` across all 4 steps (**≥ 90%** lines, statements, branches, functions) | `ci/scripts/run-frontend-checks.sh` | `./ci/scripts/run-frontend-checks.sh local` | Fix the failing lockfile, TS error, Vitest test, coverage gap, or Vite build error reported in container output | Verified locally; Jenkins run pending |
| **Mutation tests (PIT)** | Mutates bytecode in service classes and verifies unit tests catch the mutations | Verifies assertions actually test behavior, not just execute lines | `pitest-maven:1.31.1`, `pitest-junit5-plugin:1.2.3` | Jenkins | Jenkins build | Mutation score **≥ 85%** on configured service classes | `ci/scripts/run-pit.sh` | `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home ./ci/scripts/run-pit.sh` | Inspect `backend/target/pit-reports/` and strengthen unit test assertions for surviving mutants | Passed (Jenkins `#6`: 189/207 = `91%`) |
| **SonarQube & Quality Gate** | Runs static analysis + imports JaCoCo XML; Jenkins waits for Quality Gate webhook | Catches bugs, vulnerabilities, hotspots, duplication, and regressions | `sonarqube:26.12.0.136340-community`, `sonar-maven-plugin:5.9.0.7382` | Jenkins (local only — not in GitHub Actions) | Jenkins build | `ANALYSIS SUCCESSFUL` and Quality Gate status `OK` | `ci/scripts/run-sonar.sh` | Set `SONAR_HOST_URL` & `SONAR_TOKEN`, then `./ci/scripts/run-sonar.sh` | Open `http://127.0.0.1:9000/dashboard?id=eventripple-backend` and fix the reported issue or review false positives with the team | Passed (Jenkins `#6`) |
| **Docker build** | Builds runtime image from `backend/Dockerfile` (pinned Temurin 25.0.2 JDK/JRE, Ubuntu 24.04, `apt-get upgrade`, non-root user) | Ensures the deployable container image compiles and packages cleanly | Docker `29.x`, `eclipse-temurin:25.0.2_10-jdk` / `25.0.2_10-jre` | Jenkins | Jenkins build | `docker build` exits `0` | `ci/scripts/run-docker-build.sh` | `./ci/scripts/run-docker-build.sh eventripple-backend:local` | Check Dockerfile layer error output; ensure pinned base images are reachable | Passed (Jenkins `#6`) |
| **Trivy image scan** | Scans the built backend image OS packages and `app.jar` for `HIGH` and `CRITICAL` CVEs (no ignore list) | Blocks shipping images with known serious vulnerabilities | `aquasec/trivy:0.77.0` | Jenkins | Jenkins build | Exit `0` (`0 HIGH`, `0 CRITICAL`) | `ci/scripts/run-trivy-image.sh` | `./ci/scripts/run-trivy-image.sh eventripple-backend:local` | Upgrade vulnerable OS packages or bump the affected pinned dependency/base image | Passed (Jenkins `#6`: `0` / `0`) |
| **Isolated smoke test** | Spins up ephemeral Docker network, `mysql:8.4.13.1`, `rabbitmq:4.4.2-management`, and built app with random creds (no host ports, no dev volumes); checks readiness & health, then deletes temp resources | Proves the packaged Docker image boots, migrates, connects to DB & RabbitMQ, and reports `UP` without touching dev data | Docker CLI + `curl` | Jenkins | Jenkins build | Both `/actuator/health/readiness` and `/actuator/health` return `"status":"UP"` | `ci/scripts/run-smoke-test.sh` | `./ci/scripts/run-smoke-test.sh eventripple-backend:local local` | Read the printed `docker logs` tail on timeout; verify env vars, Flyway, and health endpoints | Passed (Jenkins `#6`) |
| **Actionlint** | Lints all `.github/workflows/*.yml` files for YAML syntax, expressions, permissions, and runner issues | Catches broken GitHub Actions workflows before merge | `rhysd/actionlint:1.7.12` | GitHub Actions | PR (`opened`, `synchronize`, `reopened`) | Exit `0` (0 errors, 0 warnings) | `ci/scripts/run-actionlint.sh` | `./ci/scripts/run-actionlint.sh local` | Fix the workflow file/line reported by `actionlint` | Passed locally (`0` errors; GitHub not yet run) |

---

## Notes on unverified runs
- **GitHub Actions workflows** have been linted locally with `actionlint`, and shared scripts have been run locally, but none of the 6 workflows have executed on GitHub yet because commits have not been pushed.
- **Jenkins Build `#7`** using the new `ci/Jenkinsfile` (including `Frontend Checks`) and `ci/scripts/*` paths has **not yet run**.
- **Open SonarQube items (4):** `java:S4502` (`SecurityConfig.java:50`), `java:S2077` (`PartitionMaintenanceJob.java:89`, `OutboxRelay.java:141`), and `java:S9352` (`NotificationSender.java:39`) were verified in code as false positives but left unmarked in SonarQube awaiting approval.

## GitHub webhook via smee.io (auto-trigger on push to `main`)

Jenkins stays bound strictly to `127.0.0.1:8085`. A pinned `smee` container (`node:22.20.0-bookworm-slim` + `smee-client@5.0.0`) connects outbound to your private `smee.io` channel and relays push payloads internally to `http://jenkins:8080/github-webhook/`.

1. **Create a smee channel:** open https://smee.io → **Start a new channel**, copy the URL into `ci/.env.smee` (gitignored; see `ci/.env.smee.example`):
   ```text
   SMEE_URL=https://smee.io/<your-private-channel>
   ```
2. **Add the GitHub webhook:** `Mayur-k-s/eventripple` → **Settings → Webhooks → Add webhook** with Payload URL = your `smee.io` URL, Content type = `application/json`, *Just the push event*, Active = checked.
3. **Update the Jenkins job once:** in `http://127.0.0.1:8085/job/eventripple/configure`, change **Repository URL** from `/workspace/eventripple` to `https://github.com/Mayur-k-s/eventripple.git` (`*/main`, Script Path `ci/Jenkinsfile`, no shallow clone) and check **GitHub hook trigger for GITScm polling**. Save.
4. **Start/recreate `jenkins` and `smee`:**
   ```bash
   docker compose -f ci/docker-compose.ci.yml up -d --build jenkins smee
   ```
5. **Run one build:** click **Build Now** once so `triggers { githubPush() }` in `ci/Jenkinsfile` registers.

**Note:** `SMEE_URL` is read from env inside Node (`relay.mjs`) and never passed on CLI arguments or logged. Standard `GitHubPushTrigger` matches the repository URL and triggers a real `git fetch` from GitHub without exposing Jenkins login/UI; keep `SMEE_URL` private to prevent spam triggers.

### Roll back to local repo checkout

1. Stop the relay: `docker compose -f ci/docker-compose.ci.yml stop smee`
2. In `http://127.0.0.1:8085/job/eventripple/configure`, set **Repository URL** back to `/workspace/eventripple` (the read-only mount and `ALLOW_LOCAL_CHECKOUT=true` remain in `ci/docker-compose.ci.yml`) and uncheck **GitHub hook trigger for GITScm polling**. Save.
3. *(If needed)* restore the backed-up `eventripple-config.xml` or `jenkins-home.tar.gz` volume archive.
