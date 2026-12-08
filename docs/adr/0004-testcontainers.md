# ADR 0004: Tests run against a throwaway PostGIS via Testcontainers

Date: 2026-12-05
Status: Accepted

## Context
After step 1.2, tests needed the Docker dev DB running (see ADR 0003).
That makes tests fail when the DB is down, and lets tests read and
write my real dev data. Tests need a real PostGIS database of their own.

## Decision
- Tests use Testcontainers to start their own PostgreSQL container
- Same image as compose.yaml: postgis/postgis:17-3.5, so tests run on
  the same Postgres and PostGIS versions as dev
- @ServiceConnection gives Spring the container's URL, user and password,
  so tests never read .env
- Flyway runs the normal migrations against the container, so the test
  schema is built the same way as the dev schema
- Tests no longer depend on the dev DB; only Docker has to be running

## Alternatives considered
- H2 in-memory DB: rejected. It has no PostGIS support, so spatial
  columns and queries couldn't be tested.
- Sharing the dev DB: rejected. Tests could break or delete dev data,
  and results would depend on whatever data happened to be there.

## Consequences
- Every test run starts from a clean, fully migrated database.
- A broken migration fails the tests, not just app startup.
- Docker must be running to run tests; the first run downloads the image.
- Test startup is a few seconds slower while the container boots.
- When compose.yaml's image changes, the test image must change too.
