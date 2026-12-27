package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.runloop.run.Run;
import com.runloop.run.RunRepository;
import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Run mapping against a real PostGIS (Testcontainers): spatial round trip,
 * the generated distance, ordering, and ON DELETE CASCADE. Lives in com.runloop
 * because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RunRepositoryTest {

	// Every shape this factory makes is labelled SRID 4326 (WGS 84, GPS coordinates)
	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	// ~1 km due north near Central Park, written lon, lat (x, y)
	private static final double LON = -73.9665;
	private static final double LAT_START = 40.7812;
	private static final double LAT_END = 40.7902;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RunRepository runRepository;

	private User runner;

	@BeforeEach
	void freshRunner() {
		userRepository.deleteAll(); // ON DELETE CASCADE empties runs as well
		runner = userRepository.save(new User("runner@x.com", "not-a-real-hash", "Runner"));
	}

	/** Builds a GPS LineString from alternating values: lon1, lat1, lon2, lat2, ... */
	private static LineString line(double... lonLat) {
		if (lonLat.length % 2 != 0) {
			throw new IllegalArgumentException("Need longitude/latitude pairs");
		}
		Coordinate[] coords = new Coordinate[lonLat.length / 2];
		for (int i = 0; i < coords.length; i++) {
			coords[i] = new Coordinate(lonLat[2 * i], lonLat[2 * i + 1]);
		}
		return GPS.createLineString(coords);
	}

	/** A run starting at the given time, lasting 10 minutes, on the 1 km line. */
	private Run runAt(String startedAt) {
		Instant start = Instant.parse(startedAt); // fixed, microsecond-safe times
		return new Run(runner.getId(), start, start.plus(Duration.ofMinutes(10)),
				line(LON, LAT_START, LON, LAT_END));
	}

	@Test
	void distanceIsComputedByPostgresInMetres() {
		Run saved = runRepository.save(runAt("2026-12-01T07:00:00Z"));

		Run reloaded = runRepository.findById(saved.getId()).orElseThrow();
		assertEquals(1000, reloaded.getDistanceM(), 5); // 0.009 degrees of latitude ~ 1 km
	}

	@Test
	void routeKeepsLongitudeAsXAndLatitudeAsY() {
		Run saved = runRepository.save(runAt("2026-12-01T07:00:00Z"));

		LineString route = runRepository.findById(saved.getId()).orElseThrow().getRoute();
		Coordinate first = route.getCoordinateN(0);
		assertEquals(LON, first.x, 1e-9);       // x = longitude (east-west)
		assertEquals(LAT_START, first.y, 1e-9); // y = latitude (north-south)
		assertEquals(4326, route.getSRID());
	}

	@Test
	void runsComeBackNewestFirst() {
		runRepository.save(runAt("2026-12-02T07:00:00Z"));
		runRepository.save(runAt("2026-12-03T07:00:00Z"));
		runRepository.save(runAt("2026-12-01T07:00:00Z"));

		List<Instant> starts = runRepository.findByUserIdOrderByStartedAtDesc(runner.getId()).stream()
			.map(Run::getStartedAt)
			.toList();
		assertEquals(List.of(
				Instant.parse("2026-12-03T07:00:00Z"),
				Instant.parse("2026-12-02T07:00:00Z"),
				Instant.parse("2026-12-01T07:00:00Z")), starts);
	}

	@Test
	void deletingTheUserDeletesTheirRuns() {
		runRepository.save(runAt("2026-12-01T07:00:00Z"));

		userRepository.delete(runner);

		assertTrue(runRepository.findByUserIdOrderByStartedAtDesc(runner.getId()).isEmpty());
		assertEquals(0, runRepository.count());
	}
}
