# Runloop

Running app: record runs, generate ~3-mile loop routes, run groups.
Monorepo: backend/ (Spring Boot), mobile/ (Expo/React Native), docs/adr/ (decisions).

## Stack
- Backend: Java 25 (LTS), Spring Boot 4, Spring Security, Spring Data JPA + Hibernate Spatial, Flyway
- Database: PostgreSQL 17 + PostGIS 3.5 (Docker)
- Mobile: Expo (dev builds, not Expo Go), React Native, TypeScript, MapLibre
- Routing: GraphHopper (later). Push: FCM/APNs (later)

## Local dev
- Start DB: `docker compose up -d`
- DB: localhost:5433, database `runloop`, user `runloop`, password in `.env` (never read or print it)

## How we work. Follow these every session.
1. I am the decision-maker. Before writing code, explain the plan in plain English and wait for my approval.
2. One small step at a time. Change no more than 3 files per step.
3. Every step ends with a way for me to verify it: a command, a test or something I can see.
4. Never break working code. Run existing tests before saying a step is done.
5. After each change, explain what each file does and why it exists.
6. Do not commit. I review the diff and commit myself.
7. Do not add a dependency without asking first and explaining why.
8. Never touch `.env` or any secrets.
9. When we make a design decision, remind me to record it in docs/adr/.
10. If you start the app to verify something, stop it before you finish.

## Current status
Step 0 (setup) in progress. See docs/adr/ for decisions made so far.
