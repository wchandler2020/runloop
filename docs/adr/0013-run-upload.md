# ADR 0013: Run upload (POST /api/runs)

Date: 2026-12-27
Status: Accepted

## Context
With the runs table in place (ADR 0012), the mobile app needs to upload a
finished run. Step 2b adds the first authenticated write endpoint. It must
make sure a run always belongs to the caller, and turn bad input into
clear 400s instead of database 500s.

## Decision
- POST /api/runs (RunController, RunService in com.runloop.run), behind
  the bearer-token filter (ADR 0011)
- Request: {startedAt, endedAt, points: [[lon, lat], ...]}
  - each point is a GeoJSON position, [longitude, latitude], the order
    MapLibre and GeoJSON use, so the app sends what it already has
  - a point is exactly 2 values (Position record read with
    @JsonFormat(shape = ARRAY)); altitude, a GeoJSON third value, is not
    accepted yet
- The owner comes only from the JWT sub. The request record has no
  userId field; unknown body fields are ignored by Jackson, so a userId
  in the JSON has nowhere to go. A test confirms the run belongs to the
  token's user even when the body names another user
- Validation (400 with the errors map, ADR 0008):
  - 2 to 20,000 points (@Size). 20,000 is ~5.5 hours at one point per
    second, ~800 KB of JSON
  - lon -180..180, lat -90..90 per point; errors name the point,
    e.g. errors['points[0].lat']
  - startedAt and endedAt required; endedAt after startedAt via
    @AssertTrue isEndedAfterStarted() (errors.endedAfterStarted), so it
    is a 400 rather than the runs_ended_after_started CHECK's 500. Null
    times pass this check, because @NotNull already reports them. Equal
    times fail, matching the CHECK's strict >
- Points are converted to JTS Coordinate(x = lon, y = lat) in the
  controller: the one place JSON order meets JTS. RunService builds the
  SRID 4326 LineString and calls saveAndFlush, so the INSERT runs inside
  its try and distance_m comes back from Postgres
- A token whose user was deleted: the runs_user_id_fkey violation is
  caught and becomes 401 "User no longer exists" (same pattern as
  users_email_key → 409, ADR 0007). Any other integrity violation is
  rethrown
- Response 201: {id, startedAt, endedAt, distanceM, durationSeconds};
  distanceM is the Postgres-generated value, durationSeconds is
  endedAt − startedAt
- Tests (RunControllerTest, real tokens, Testcontainers): valid upload,
  no token, 1 point, latitude out of range, reversed times, body userId
  ignored, deleted user

## Alternatives considered
- A userId field in the request, checked against the token: rejected.
  A field that must always equal the token adds nothing but a way to
  get it wrong.
- An existsById pre-check before saving: rejected. It costs an extra
  query and still races with a delete; the foreign key is the real
  guarantee, so its violation is translated instead.
- Points as [lat, lon] or {lat, lon} objects: rejected. GeoJSON order
  avoids any swap between the app, JSON, JTS and PostGIS.
- Leaving the time order to the DB CHECK: rejected. A 500 tells the app
  nothing; the CHECK stays as a backstop.

## Consequences
- A client can't record runs for someone else; the body has no say in
  the owner.
- [lon, lat, alt] gets a 400 for unreadable JSON, without an errors map.
  Accepting altitude later is a new decision.
- Unknown fields being ignored is Jackson's default in Boot 4. If that
  default ever changed to strict, the body-userId test would show it.
- Uploads over 20,000 points are rejected; very long runs would need
  thinning on the phone or a higher cap.
- The FK translation depends on the constraint name runs_user_id_fkey;
  renaming it in a migration would turn a deleted user's upload back
  into a 500. The deleted-user test guards that.
