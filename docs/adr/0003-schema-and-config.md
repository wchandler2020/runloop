# ADR 0003: Flyway owns the schema; config reads secrets from .env

Date: 2026-12-05
Status: Accepted

## Context
Connecting the backend to PostgreSQL/PostGIS. Needed to decide who
creates and changes tables, and how the app gets the DB password.

## Decision
- Flyway owns the schema: every change is a numbered SQL file
  (V1__, V2__, ...) in backend/src/main/resources/db/migration/
- Hibernate only validates (ddl-auto=validate); it never creates or
  alters tables
- Applied migrations are never edited; fixes go in a new migration
- The password lives only in the repo-root .env, loaded with
  spring.config.import=optional:file:../.env[.properties]; production
  can supply POSTGRES_PASSWORD as an environment variable instead
- open-in-view disabled so DB connections aren't held for the whole request

## Alternatives considered
- ddl-auto=update: rejected. Hibernate would change tables silently,
  with no reviewable history.
- Password hardcoded in application.properties: rejected. It would be
  committed to git.

## Consequences
- The schema history is readable SQL, the same on every machine.
- Tests currently need the Docker DB running (fixed in step 1.3).
- The app must be started from backend/ so ../.env resolves.
