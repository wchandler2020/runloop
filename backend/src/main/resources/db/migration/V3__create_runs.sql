-- Recorded runs. Distance is computed by Postgres from the route, so the two can never disagree.
-- Coordinates are WGS 84 (SRID 4326, what GPS uses) in longitude, latitude order.
CREATE TABLE runs (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    started_at  timestamptz NOT NULL,
    ended_at    timestamptz NOT NULL,
    route       geometry(LineString, 4326) NOT NULL,
    -- Metres along the Earth's surface (geography), not degrees. Postgres computes it; the app can't write it.
    distance_m  double precision NOT NULL GENERATED ALWAYS AS (ST_Length(route::geography)) STORED,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT runs_ended_after_started CHECK (ended_at > started_at),
    CONSTRAINT runs_distance_nonnegative CHECK (distance_m >= 0)
);

-- TODO(human): two indexes
-- "My runs, newest first"; also serves the user_id lookups that ON DELETE CASCADE does
CREATE INDEX runs_user_started_idx on runs(user_id, started_at DESC);
-- Spatial index for future "runs near here" / "routes crossing this area" queries
CREATE INDEX runs_route_gist_idx ON runs USING gist (route);
