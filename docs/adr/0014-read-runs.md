# ADR 0014: Reading runs back (GET /api/runs, GET /api/runs/{id})

Date: 2026-12-28
Status: Accepted

## Context
After ADR 0013 the app can upload runs but not read them. Step 2c adds a
list of the caller's runs and a detail view with the route. Runs are
location history: they show where someone lives and when they are out, so
one user must never be able to read another's. Routes can hold up to
20,000 points, so the list must stay small.

## Decision
- Both endpoints are in RunController and need a bearer token (ADR 0011).
  The user id always comes from the token's sub
- GET /api/runs/{id} looks the run up with
  RunRepository.findByIdAndUserId(id, tokenUserId):
  - the owner check is part of the query, so there is no "load, then
    check the owner" step that a later endpoint could forget (IDOR:
    returning an object by id without checking who asks)
  - another user's run returns 404 "Run not found", not 403. The body is
    identical to the one for a nonexistent id; only "instance" differs,
    because it is the request path. A 403 would confirm that the run
    exists
  - a malformed id returns 400: the base ResponseEntityExceptionHandler
    already handles the type mismatch (ADR 0008), no new code
- GET /api/runs returns summaries through a closed projection,
  RunRepository.RunSummary (id, startedAt, endedAt, distanceM). Spring
  Data selects only those columns; the logged SQL confirms that route is
  not read:
  select id, started_at, ended_at, distance_m from runs where user_id=?
  order by started_at desc, id desc fetch first ? rows only
- Paging with a Spring Data Slice:
  - response {items, page, size, hasNext}, our own record (Spring Data's
    PageImpl JSON shape is not stable)
  - the Slice fetches size + 1 rows to decide hasNext, so there is no
    COUNT query per request
  - page and size query parameters; default size 20; a size above 100 is
    lowered to 100; page < 0 or size < 1 is a 400 (method validation)
  - list items use the same RunResponse shape as the upload response
    (id, startedAt, endedAt, distanceM, durationSeconds)
- Sort: started_at DESC, then id DESC as a tie-breaker, so two runs with
  the same start time keep the same order on every request and pages
  never repeat or skip a run. runs_user_started_idx (ADR 0012) covers
  the main order
- The detail response is the summary fields plus route as a GeoJSON
  LineString: {"type":"LineString","coordinates":[[lon, lat], ...]}
  - longitude first (JTS x), the same order as the upload (ADR 0013) and
    MapLibre
  - only x and y: JTS sets z to NaN for 2D points, and NaN is not valid
    JSON
- Reads go straight to RunRepository from the controller, with no
  RunService method, as for GET /api/me (ADR 0011). There is no logic
  beyond the owner-scoped lookup
- Tests (RunControllerTest): only my runs, newest first, no route in the
  list; another user's run gets the same 404 as a random id; route
  longitude first; size 500 capped to 100; page -1 is 400; malformed id
  is 400; no token is 401 on both endpoints

## Alternatives considered
- findById plus an owner check returning 403: rejected. It reveals that
  the run exists, and the check is easy to forget in a later endpoint.
- Page with totalElements/totalPages: rejected for now. It costs a COUNT
  query on every request, and a mobile list that loads more as you
  scroll only needs hasNext.
- Returning full Run entities in the list: rejected. It loads every
  route, up to 20,000 points each.
- Rejecting a size above 100 with 400: rejected. Lowering it is simpler
  for clients and still bounds the query.
- A RunService read method: rejected for now. It would only pass the
  call through.

## Consequences
- Later endpoints on one run (update, delete, share) should use
  findByIdAndUserId too, never findById.
- The app can't show a total run count from the list; that needs a
  separate endpoint or a later switch to Page.
- Page-number paging can still repeat or skip a run when one is uploaded
  or deleted between two page requests. Keyset paging (after the last
  startedAt and id) would fix that if it becomes a problem.
- The detail endpoint returns the whole route in one response, up to
  20,000 positions (~800 KB). Simplifying routes for display is left
  for later.
- If reads gain rules later (sharing, groups), they move into a service.
