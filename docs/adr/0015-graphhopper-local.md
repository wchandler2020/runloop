# ADR 0015: GraphHopper running locally

Date: 2026-12-28
Status: Accepted

## Context
Runloop will generate ~3-mile loop routes. Step 3a runs the GraphHopper
routing engine locally in Docker, next to the database, so later backend
steps can ask it for round trips over HTTP. No Java code changes yet.

## Decision
- Image: israelhikingmap/graphhopper:11.0, pinned by tag and digest
  (sha256:e77e14e48ea69ea7bb0eb71ddc9d583e5ce85dd295475572371f72ed4880a1ff)
  - GraphHopper publishes no official image and does not support Docker;
    its README links to this community image, which is actively built
  - pinned by digest because the 11.0 tag has been rebuilt before
  - 11.0 is the newest stable tag. GraphHopper itself is at 11.1, but the
    image has no 11.1 tag, and 12.0-pre3 is a pre-release
  - the pinned image runs Java 21, not the Java 25 in the image repo's
    current Dockerfile; it works as is
- Map data: the Illinois extract from Geofabrik
  (download.geofabrik.de/north-america/us/illinois/illinois-latest.osm.pbf,
  ~350 MB), checked against Geofabrik's .md5
  - kept in graphhopper/data/, together with the built graph cache
  - gitignored: graphhopper/data/, *.osm.pbf and graph-cache/ anywhere
- One profile, foot, using GraphHopper's built-in foot.json custom model.
  foot_elevation.json is left out: it needs SRTM elevation downloads
- No CH (profiles_ch: []), LM (landmarks, hybrid mode) for foot:
  - algorithm=round_trip only works with a flexible solver; GraphHopper
    11.0's Router throws for CH. LMSolver extends FlexSolver, so round
    trips work with LM, and no ch.disable=true is needed per request
- graph.encoded_values: exactly the values foot.json reads (foot_access,
  foot_priority, foot_average_speed, foot_road_access, hike_rating,
  mtb_rating, country, road_class)
- import.osm.ignored_highways: motorway, construction. GraphHopper 11
  refuses to start without the setting; these are road types no one can
  run on, so footways, paths and steps all stay in the graph
- Heap: JAVA_OPTS -Xmx4g -Xms1g. The Illinois import peaked at ~2.5 GB;
  serving uses ~1.3 GB. Docker Desktop's 7.75 GB (of the Mac's 16 GB) is
  enough, so its limit was not raised
- Ports are published on 127.0.0.1 only:
  - GraphHopper: 127.0.0.1:8989. Inside the container it binds 0.0.0.0,
    so Docker's port mapping can reach it; the admin port 8990 is not
    published
  - the DB was "5433:5432", which listens on every network interface (the
    Wi-Fi included). It is now "127.0.0.1:5433:5432"
- The first start imports the map (~5 minutes, of which landmarks took
  203 s); later starts load the cache in ~4 s

## Alternatives considered
- Building our own image from GraphHopper's source: rejected for now.
  More to maintain, for the same jar.
- The tag without a digest: rejected. A rebuilt tag could silently
  change what runs.
- CH (speed mode): rejected. It can't answer round trips.
- Flexible only, no LM: rejected. Fastest import, but long routes would
  be slow, and LM is what longer routes will need later.
- foot with elevation: deferred. Needs SRTM data; Illinois is mostly flat.
- A smaller extract (Chicago only, cut from Illinois with a tool like
  osmium): rejected for now. An extra tool and step, and Illinois
  already imports in minutes.

## Consequences
- Gotcha: the image's start script always sets the cache path itself
  (-Ddw.graphhopper.graph.location, default /data/default-gh), and that
  override beats graph.location in config.yml. Its -i flag for the map
  file had no effect, and the overrides only took effect once the keys
  existed in config.yml. So:
  - config.yml sets both datareader.file and graph.location
  - compose.yaml passes -o /data/graph-cache, matching graph.location
- Measured round trips from Grant Park (41.8757, -87.6189), target
  4828 m, seeds 0-4: 6982, 3004, 4520, 4465 and 779 m (+45% to -84%).
  Every one is a closed loop, but only 2 of 5 are near the target;
  forcing heading=270 (west, away from the lake) gave only -15% or +45%.
  round_trip.distance is a goal, not a constraint, so a single request
  is not reliable. The backend will need to try several seeds and pick
  the closest; that is a decision for a later step.
- New map data means deleting graphhopper/data/graph-cache and importing
  again (~5 minutes).
- Routes outside Illinois are impossible until a larger extract is used.
- The DB is no longer reachable from other devices on the network. A
  phone testing against the dev backend still works, because it talks
  to the backend, not to Postgres.
