# ADR 0001: Core stack for Runloop

Date: 2026-11-25
Status: Accepted

## Context
Rebuilding the running app from scratch so I understand and own every
decision. Needs: GPS run recording, ~3-mile loop route generation,
groups. Developing on an Intel MacBook Pro (16 GB).

## Decision
- Backend: Spring Boot 4 on Java 25 LTS, Spring Data JPA + Hibernate Spatial, Flyway
- Database: PostgreSQL 17 + PostGIS in Docker
- Mobile: Expo / React Native with dev builds
- Routing: GraphHopper (added in step 3)

## Alternatives considered
- Flutter: rejected. I already know React, so no new language on top of a restart.
- Valhalla: rejected. It has no built-in loop generation; GraphHopper's
  round_trip does this, and it's Java like the backend.
- Redis, TimescaleDB, WebSockets on day one: deferred. Plain Postgres
  handles early scale. Add each only when a real need shows up.
- Java 26: not used. Short-term release; 25 is LTS.

## Consequences
- Fewer moving parts, so every piece is understandable.
- Intel Mac will stop getting new Xcode versions; iOS release builds will
  use Expo's cloud build service (EAS Build).
- DB runs on host port 5433 to avoid clashing with other local Postgres.
