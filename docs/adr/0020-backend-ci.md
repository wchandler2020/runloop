# ADR 0020: Backend CI

Date: 2026-12-31
Status: Accepted

## Context
Until now the backend tests ran only when someone ran ./mvnw test on
their own machine. A change that broke a test could reach main without
anyone noticing. Step 5d adds a GitHub Actions workflow that runs the
tests on every push and pull request to main.

The tests already use a throwaway PostGIS container (Testcontainers,
ADR 0004), and GitHub's ubuntu runners have Docker. So the workflow can
run the same suite as on a laptop, with no database service to set up.

## Decision
- Workflow: .github/workflows/backend-ci.yml, one job ("test") on
  ubuntu-latest.
  - Triggers: push to main and pull_request to main. No paths filter:
    every push and PR runs it.
  - Steps: check out, set up Java, ./mvnw --batch-mode
    --no-transfer-progress test in backend/, upload reports on failure.
  - timeout-minutes: 20, so a hung run (a stuck container pull, say)
    stops instead of using the default 6 hours.
- Java: Temurin 25 through actions/setup-java, the same version as
  <java.version> in pom.xml (ADR 0002).
  - cache: maven caches ~/.m2. cache-dependency-path is backend/pom.xml,
    because the pom is not at the repo root. The key changes when the
    pom changes.
  - Maven comes from the wrapper (3.10.2, .mvn/wrapper), not from the
    runner's Maven, so CI and laptops build with the same version.
- Actions: only GitHub's own (actions/ org), no third-party actions.
  Each is pinned to a full commit SHA, with the version in a comment:
  - actions/checkout 3d3c42e5aac5ba805825da76410c181273ba90b1 (v7.0.1)
  - actions/setup-java d1374f8ac74474200d16ef8ecee22c7ae7a51880 (v6.3.0)
  - actions/upload-artifact cf430e030ddbb5b0abf93d22962f4752f3646cd9
    (v7.0.2)
  - The SHAs came from git ls-remote on each action's repo. None of the
    tags has a ^{} entry, so they are lightweight tags and each SHA is
    the commit itself, not an annotated tag object.
- Least privilege:
  - permissions: contents: read for the whole workflow. The job only
    reads the code; it writes no PR comments, statuses or releases.
  - actions/checkout uses persist-credentials: false. The job never
    pushes, so the token is not stored in .git/config where later steps
    (the Maven build, any plugin) could read it.
- Tests must not need .env or a live GraphHopper. The runner has
  neither, and no secrets are configured in GitHub:
  - spring.config.import=optional:file:../.env[.properties] is
    optional, so a missing .env is skipped.
  - jwt.secret comes from src/test/resources/config/application.properties,
    a test-only value loaded on top of the main properties.
  - @ServiceConnection in TestcontainersConfiguration replaces
    spring.datasource.*, so ${POSTGRES_PASSWORD} is never used.
  - GraphHopperClientTest uses a fake server (and localhost:1 for the
    refused-connection case). LoopRouteServiceTest and
    RouteControllerTest mock their GraphHopper side. GraphHopperClient
    opens no connection at startup (ADR 0015, 0016).
  - Checked before writing the workflow: a fresh git clone (no .env, no
    graphhopper/data) passed all 119 tests, also with TZ=UTC as on the
    runner.
- Concurrency: group backend-ci-${{ github.ref }} with
  cancel-in-progress: true. A new push to a branch or PR cancels that
  branch's older run. On a PR the ref is refs/pull/N/merge, so PRs do
  not cancel each other or main.
- Failure reports: if any step fails, actions/upload-artifact uploads
  backend/target/surefire-reports/ as "surefire-reports", kept 7 days.
  The path starts with backend/ because working-directory applies only
  to run: steps, not uses: steps.

## Result
The first run on main passed: 119 tests, 0 failures.

## Alternatives considered
- Pinning to tags (@v7 or @v7.0.1): rejected. A tag can be moved to
  other code, and a SHA cannot.
- A Postgres service container in the workflow instead of
  Testcontainers: rejected. The tests would behave differently in CI
  and on laptops, and the image would be defined in two places.
- Storing a JWT secret or a DB password as GitHub secrets: rejected.
  The tests don't need them, and a workflow without secrets has nothing
  to leak.
- A paths filter (run only when backend/ changes): rejected for now.
  The request was every push and PR, and the repo is mostly backend
  today. It can be added once mobile/ gets its own CI.
- The default token permissions: rejected. They can include write
  access the job never uses.
- A Maven installed on the runner: rejected. Its version would drift
  from the wrapper's.

## Consequences
- Pinned SHAs don't update themselves. Security fixes in the actions
  arrive only when someone bumps the pins (see Follow-ups).
- Every run pulls postgis/postgis:17-3.5 and testcontainers/ryuk from
  Docker Hub. Docker Hub rate limits or outages can fail a run that has
  nothing wrong with the code. Rerunning the job is the fix.
- The runner uses UTC and laptops use local time. Tests that depend on
  the time zone have to set it themselves (the leaderboard tests use a
  frozen Clock and the time-zone property, ADR 0019). A new test that
  relies on the machine's zone could pass locally and fail in CI.
- A new test that needs .env, a secret or a running GraphHopper will
  fail in CI. That is on purpose: CI enforces the rule.
- A red run does not block merging unless the check is made required
  in branch protection, which is a repository setting, not this file.
- Only the backend is covered. mobile/ has no CI yet.

## Follow-ups
- Dependabot for action updates: add .github/dependabot.yml with
  package-ecosystem: github-actions. It opens PRs that bump the pinned
  SHAs and their version comments, and each PR runs this workflow.
  Dependabot is a GitHub feature, not a project dependency.
