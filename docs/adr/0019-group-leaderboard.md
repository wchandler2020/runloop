# ADR 0019: Group leaderboard

Date: 2026-12-30
Status: Accepted

## Context
Run groups exist (ADR 0017) with endpoints for creating, joining,
viewing and leaving them (ADR 0018). Step 5c adds a weekly leaderboard
so members can compare how far they ran.

The design follows Strava club leaderboards: a calendar week, a
current and a previous week, members ranked by distance, and the week
measured in the club's time zone. Two differences, on purpose or for
now:
- Strava places each member's activities using that member's own
  profile time zone. Runloop uses one zone for every run in the week
  (see Decision).
- Strava shows the top 100 (web) or top 10 (app). Runloop groups are
  small friend groups, so every member is returned.

Step 5c was built in four parts: week boundaries and a Clock, the
query, the service, and the endpoint.

## Decision
- Endpoint: GET /api/groups/{id}/leaderboard?week=current|previous,
  default current. Members only.
- Outsiders get 404 "Group not found", the same body as GET
  /api/groups/{id} for a group that doesn't exist (ADR 0018), so the
  response never confirms the group exists.
- Response: {weekStart, weekEnd, timeZone, rows}. Each row is {rank,
  userId, displayName, totalDistanceM, runCount}.
  - timeZone is the IANA ID the week was measured in, so the app can
    label the week ("weeks start Monday 00:00 Chicago time").
  - Display names only, no emails (as for member lists, ADR 0018).
    The HTTP test scans the whole body for "@x.com" and "email".
- Who is on the board:
  - Every current member, including those with no runs that week, at
    0 m and 0 runs, ranked last.
  - A run counts whenever its runner joined: runs from before joining
    count. joined_at is not checked.
- Ties: RANK(). Equal distances share a rank and leave a gap (1, 1, 3).
  Within a rank, rows are ordered by display name, then user id, so the
  order never depends on the plan Postgres picks.
- Weeks:
  - Monday 00:00 to the next Monday 00:00, local time, in one zone for
    every group: leaderboard.time-zone=America/Chicago. A per-group
    zone comes later, with a V5 migration.
  - Half-open: a run counts if start <= started_at < end. A run at
    exactly Monday 00:00 belongs to one week only.
  - Computed in Java, not SQL (LeaderboardWeek.of): the instant is
    converted to a local date in the zone, moved back to Monday
    (previousOrSame), and both ends are built from local dates with
    atStartOfDay(zone). Weeks with a daylight-saving change are 167 or
    169 hours long, and both ends are still local midnight. PREVIOUS
    moves the Monday back one week.
  - The zone is an IANA ID, so daylight saving is handled. Spring
    converts it to a ZoneId at startup: an unknown ID fails there, not
    on the first request.
- Clock: a Clock bean (ClockConfig, Clock.systemUTC()) supplies "now".
  Only its instant is used; the zone always comes from the property,
  never from the clock or the server. Tests pass Clock.fixed(...).
- Query: one native SQL query (GroupMemberRepository.findLeaderboard),
  aggregated by Postgres. It starts from group_members, joins users for
  display names, and LEFT JOINs runs by user id.
  - The time window is in the LEFT JOIN's ON clause, not in WHERE. In
    WHERE it would drop members with no runs (their r.started_at is
    NULL) and turn the LEFT JOIN into an inner join.
  - COUNT(r.id), not COUNT(*): a member with no runs still has one
    joined row, all NULLs, which COUNT(*) would count as a run.
  - COALESCE(SUM(...), 0): no runs is 0 m, not null.
  - Aliases are quoted ("userId"), because Postgres lowercases
    unquoted names and the projection's getters must match them.
  - Native SQL for RANK() and because runs are joined by id, not by a
    mapped relationship.
  - No new index: runs_user_started_idx (user_id, started_at DESC,
    ADR 0012) serves each member's runs in the window.
- LeaderboardService is separate from GroupService, so GroupService's
  constructors and GroupServiceTest stay unchanged.
  - It checks membership first, then computes the week, then runs the
    query.
  - The price: "Group not found" is written in both services.
    GroupControllerTest compares the leaderboard's outsider 404 body
    with the details 404 body, so the two can't drift apart unnoticed.
- The week parameter is a String, matched ignoring case
  (toLowerCase(Locale.ROOT)), not an enum parameter, because Spring's
  enum binding is case-sensitive. Surrounding spaces are not stripped.
  Anything else is 400 'week must be "current" or "previous"', which
  does not echo the value back.
- The week is parsed before the membership check: a bad value is 400
  for everyone and says nothing about whether the group exists.
- Tests:
  - LeaderboardWeekTest (plain JUnit, frozen clocks): midweek,
    previous, both edges, Monday in UTC but Sunday in Chicago, a clock
    in another zone, both daylight-saving weeks (167 h and 169 h), and
    previous across a change.
  - GroupRepositoryTest (real Postgres): ties (1, 1, 3, 4), zero-run
    members at 0, the half-open edges, only this group's members (each
    once), and everyone at rank 1 in an empty week. Its week lies
    before every joined_at, so runs from before joining are covered
    too.
  - LeaderboardServiceTest: the outsider 404, current vs previous with
    a frozen clock, and that the Spring bean reads the property and
    the real clock.
  - GroupControllerTest: 401 without a token, the default week, case
    handling, 400 for unknown values (for outsiders too), and the
    outsider 404 body.
- Live check on the dev DB: the current week as the owner (friend
  rank 1 at ~2 km, owner rank 2 at 0 m), ?week=PREVIOUS as the friend
  (the order flips), ?week=bogus (400), the outsider (404, the same
  body as a random id), and no emails in the body.

## Alternatives considered
- Hiding members with no runs: rejected. A new group would show an
  empty board until someone runs, and the whole group on the board is
  the point.
- DENSE_RANK() (1, 1, 2): rejected. Rank 2 could have several people
  above it.
- ROW_NUMBER() (always unique): rejected. The order among equals would
  be arbitrary.
- Counting only runs after joining (started_at >= joined_at): rejected.
  Someone who joins on Wednesday would lose Monday's run, and past
  weeks would leave out members who joined later.
- Each runner's own time zone (as Strava does): rejected for now.
  Users have no zone yet, and one zone per group is simpler to explain.
  It may come back with the per-group zone.
- Computing the week in SQL (date_trunc('week', ... AT TIME ZONE ...)):
  rejected. The arithmetic is harder to test, and "now" would be the
  database's clock, which a test can't freeze.
- Adding 7 days to the start Instant: rejected. It is wrong in
  daylight-saving weeks (an hour off at the end).
- Putting leaderboard() in GroupService: rejected. Both constructors
  and GroupServiceTest would change; that broke the 3-file limit per
  step.
- An enum @RequestParam: rejected. It is case-sensitive.
- Hibernate HQL with window functions: rejected. Native SQL is easier
  to read and check against Postgres.

## Consequences
- Members who leave disappear from past weeks too: leaving deletes
  their membership row, and the board starts from group_members.
- Early on Monday, before anyone has run, everyone is rank 1 (all tied
  at 0 m). If that looks odd, the app can hide the rank at 0 m without
  changing the query.
- Every week is measured in Chicago time, for every user, until the V5
  per-group zone. A runner in Berlin sees the week change at 07:00
  Monday their time. timeZone in the response lets the app say so.
- Runs from before joining count, so a new member can arrive mid-week
  near the top.
- Renaming users.display_name, runs.started_at or runs.distance_m
  breaks the native query, which Hibernate's schema validation does not
  check. GroupRepositoryTest catches it.
- The "Group not found" message exists in two places. A shared helper
  (GroupService.groupNotFound(), made package-private) would remove the
  copy; it is a one-line follow-up.
- Every member is returned, with no limit. That is fine for friend
  groups. A large group would need a top-N limit or paging.
