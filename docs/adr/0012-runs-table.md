# ADR 0012: Runs table and Run entity

Date: 2026-12-27
Status: Accepted

## Context
Runloop records runs as GPS tracks. Steps 2a-1 and 2a-2 add the storage
for them: Hibernate Spatial, migration V3 (table runs), the Run entity and
RunRepository. Later features (route generation, "runs near here") will
query routes spatially, and the app needs a trustworthy distance per run.

## Decision
- Dependency: org.hibernate.orm:hibernate-spatial, version managed by
  Boot 4.2 (${hibernate.version}, 7.4.15.Final, the same as hibernate-core).
  It brings geolatte-geom and JTS (jts-core)
- runs.route is geometry(LineString, 4326):
  - SRID 4326 is WGS 84, the coordinate system GPS reports in
  - stored as geometry (flat x/y), the type PostGIS indexes and operates
    on fastest
- Coordinate order is longitude, latitude (x = longitude, y = latitude),
  as in PostGIS, JTS and GeoJSON
- distance_m is a STORED generated column:
  GENERATED ALWAYS AS (ST_Length(route::geography)) STORED
  - verified in PostGIS 3.5.2: the functions are IMMUTABLE, so Postgres
    accepts them in a generated column; the ~1 km test line gives 999 m;
    an explicit write to the column is refused
  - the cast to geography matters: ST_Length on geometry in SRID 4326
    returns degrees, not metres
  - CHECK distance_m >= 0 kept as a backstop
- CHECK ended_at > started_at (runs_ended_after_started)
- Indexes:
  - runs_user_started_idx on (user_id, started_at DESC): "my runs,
    newest first" without a sort. Postgres does not index foreign-key
    columns by itself, so this index (user_id first) also serves the
    user_id lookups that ON DELETE CASCADE does
  - runs_route_gist_idx, GiST on route: stores a bounding box per route,
    so spatial queries can skip routes that can't match
- user_id references users(id) ON DELETE CASCADE: deleting an account
  deletes its location history in the same statement
- Run entity (com.runloop.run):
  - userId is a plain UUID column with no @ManyToOne: the foreign key
    already guarantees the user exists, and listing runs never fires one
    extra users query per run (N+1). updatable = false: a run never
    changes owner
  - route is a JTS LineString; Hibernate Spatial converts it to and from
    PostGIS
  - distanceM is a read-only Double (@Generated, insertable/updatable =
    false), like createdAt. Double, not double: null until Postgres has
    computed it, instead of a misleading 0.0
  - getters only; a constructor for the four writable fields
- RunRepository.findByUserIdOrderByStartedAtDesc(UUID)
- Tests (RunRepositoryTest, Testcontainers): ~1 km distance (±5 m),
  first point x = longitude, newest-first order, and cascade on user delete

## Alternatives considered
- The app computes distance_m: rejected. Two sources of truth that could
  disagree, and any code path (or bug) could write a wrong distance.
- geography(LineString) as the column type: rejected for now. Fewer
  functions and slower operations; metres are only needed for the
  length, which the cast gives.
- @ManyToOne User on Run: rejected. Lazy loading invites N+1 queries,
  and no use case needs the whole user from a run.
- No ON DELETE CASCADE: rejected. Deleting a user with runs would fail,
  or, without a foreign key, leave orphaned location data.

## Consequences
- The distance can never disagree with the route, and the app can't
  write a wrong one.
- The GiST index is on geometry. A query that casts route to geography
  (e.g. ST_DWithin(route::geography, ...)) can't use it; spatial queries
  should stay in geometry, or a second index will be needed then.
- Deleting an account permanently deletes its runs. Good for privacy;
  there is no undo.
- Lesson: V3's leftover "-- TODO(human): two indexes" comment was removed
  after V3 had been applied to the dev DB. Flyway stores a checksum of
  each applied migration, so the next startup failed with a checksum
  mismatch. The comment was restored (commit 9dcabbc). Applied
  migrations never change, not even comments; any change goes in a new
  migration. Testcontainers can't catch this, because every test DB is
  fresh and applies the current file from scratch.
