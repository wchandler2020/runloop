# ADR 0016: Loop routes (GraphHopperClient, LoopRouteService, GET /api/routes/loop)

Date: 2026-12-28
Status: Accepted

## Context
GraphHopper runs locally (ADR 0015), but one round trip can miss the
target distance badly: +45% to -84% from Grant Park. Step 3b turns it into
a product feature in three parts: a client that talks to GraphHopper
(3b-1), a service that asks for several loops and picks the best (3b-2),
and an authenticated endpoint the app calls (3b-3).

## Decision

### 3b-1: GraphHopperClient (com.runloop.route)
- Spring's RestClient, built by our own code: RestClient.builder() with a
  JdkClientHttpRequestFactory (java.net.http, HTTP/1.1). Boot 4 moved
  RestClient's auto-configuration (a RestClient.Builder bean and the
  spring.http.clients.* properties) into a module that is not in our pom,
  so we add no dependency and set the timeouts per client
- graphhopper.base-url=http://localhost:8989,
  graphhopper.connect-timeout=2s, graphhopper.read-timeout=5s (measured
  round trips take 6-194 ms; a hung GraphHopper must not hold request
  threads)
- roundTrip(lon, lat, distanceM, seed) requests profile=foot,
  algorithm=round_trip, points_encoded=false, instructions=false
- This class is the only place that writes GraphHopper's point=lat,lon.
  Its inputs and outputs use lon, lat. Coordinates are formatted with
  BigDecimal.toPlainString(), because Double.toString writes small values
  in scientific notation
- It returns RoundTrip(distanceM, LineString): SRID 4326, x = longitude,
  built straight from GraphHopper's GeoJSON [lon, lat] with no swap (the
  same as Run.route, ADR 0012)
- GraphHopper's JSON is read into records marked
  @JsonIgnoreProperties(ignoreUnknown = true). This RestClient does not
  use Boot's JSON mapper, so ADR 0013's "unknown fields are ignored" is
  not assumed here
- Two exceptions:
  - RouteStartNotFoundException: a 400 whose hints[].details names
    PointNotFoundException or PointOutOfBoundsException (matched on the
    class name, not the message text; a hint without details is skipped,
    because Set.of(...).contains(null) throws)
  - GraphHopperUnavailableException: connection refused, a timeout, any
    5xx, or a 200 without a route
  - any other 400 is a bug in our request and stays RestClient's own
    exception (a 500)
- Tests use MockRestServiceServer with real GraphHopper 11 bodies, plus
  one test with the real constructor against localhost:1, where nothing
  listens

### 3b-2: LoopRouteService
- loops(lon, lat, targetDistanceM) requests seeds 0..N-1
  (route.loop.seeds=6) in parallel, one virtual thread per seed
  (Executors.newVirtualThreadPerTaskExecutor in try-with-resources). The
  search takes about as long as the slowest seed; close() waits for every
  task, even when we leave early
- Ranking: closest to the target first (|distanceM - target|), ties by
  lower seed, at most 3 (MAX_CANDIDATES)
- Duplicates: two loops are the same if their points are identical
  (LineString.equalsExact). Duplicates are removed after sorting, so the
  best-ranked copy survives (the lowest seed among exact ties)
- Failure policy:
  - RouteStartNotFoundException from any seed is rethrown, the client's
    own exception object (the same start point for every seed)
  - an unavailable seed is skipped if at least one other seed answered
  - all seeds unavailable: GraphHopperUnavailableException ("All N
    round-trip requests failed"), with the first failure as its cause
  - anything else is a bug and is rethrown
- Tests use a Mockito-mocked client. A CountDownLatch proves that all 6
  requests are in flight at once, with no sleeps or timing
- This is product logic, not GraphHopper's: how many tries, what counts as
  the same loop, what "best" means and what a partial failure means are
  Runloop decisions

### 3b-3: GET /api/routes/loop
- GeoJsonLineString moved out of RunController into a shared
  com.runloop.geo package (its own refactor step, with all tests passing
  unchanged). run and route both use it without depending on each other;
  geo depends only on JTS
- GET /api/routes/loop?lat=&lon=&distanceM=, protected by deny by
  default (no SecurityConfig change):
  - lat -90..90, lon -180..180, distanceM 1000..42195 (1 km to a
    marathon), default 4828 (3 miles)
  - the query is lat first, how people write coordinates; the controller
    calls the service with (lon, lat), deliberately reversed and tested
    with verify(...)
  - response {targetDistanceM, candidates: [{seed, distanceM, route}]},
    route as a GeoJSON LineString, [lon, lat]
- GlobalExceptionHandler:
  - RouteStartNotFoundException → 400 "No route from this start point":
    the caller's input, so retrying the same point won't help
  - GraphHopperUnavailableException → 503 "Route service unavailable, try
    again": our side, usually temporary. Logged at WARN with its cause;
    the client sees only the generic detail
  - parameter validation (HandlerMethodValidationException) now gets the
    same field → message errors map as @Valid bodies (ADR 0008), keyed by
    parameter name, e.g. errors.lat. GET /api/runs?page=-1 gets it too
- Tests (RouteControllerTest) go through the real app with
  @MockitoBean LoopRouteService: 200 with lon-first coordinates and
  (lon, lat) passed to the service, the default distance, no token 401,
  lat and distanceM out of range 400 with errors (the service is never
  called), start not found 400, unavailable 503
- Live check against real GraphHopper from Grant Park: 200 in 0.85 s with
  3 loops of 4520, 4465 and 4175 m (-6%, -8%, -14%), all closed. A point
  in the lake gave 400 through the whole chain

## Alternatives considered
- Adding spring-boot-starter-restclient: rejected. A new dependency for a
  builder bean and global timeouts we can set ourselves for one client.
- Sequential seeds: rejected. Six requests would take six times as long.
- A platform-thread pool: rejected. Virtual threads need no pool size and
  cost almost nothing while waiting on the network.
- Duplicates by equal distance (to the metre): rejected. Two different
  loops of the same length would wrongly collapse.
- Duplicates by overlap (e.g. Hausdorff distance): rejected for now. Needs
  a tuned threshold and is harder to explain and test.
- Failing the whole search when one seed fails: rejected. A partial answer
  is still useful to the runner.
- Mapping both failures to 500 or both to 503: rejected. The app needs to
  tell "pick another start" from "try again".
- A request-body record (@ModelAttribute @Valid) for the query: rejected.
  Handling method validation in GlobalExceptionHandler covers every
  plain parameter, including /api/runs.

## Consequences
- The 3-mile default can still return loops well off the target (here
  -14% at best for the third candidate). The app should show each loop's
  real distance, not the target.
- Every loop search sends 6 GraphHopper requests at once. That's fine
  locally; capacity planning is needed before many users share one
  GraphHopper.
- Near-identical loops (one small detour apart) are both kept.
- The error package now imports two exception types from route. That is
  acceptable for the one global handler; if more features add their own
  exceptions, a shared base type may be worth it.
- The 503 detail is generic; why GraphHopper failed is only in the logs.
- Candidates are not saved: a seed identifies a loop only as long as the
  map data and GraphHopper version stay the same.
