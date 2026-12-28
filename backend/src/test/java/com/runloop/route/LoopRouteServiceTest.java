package com.runloop.route;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.runloop.route.GraphHopperClient.GraphHopperUnavailableException;
import com.runloop.route.GraphHopperClient.RoundTrip;
import com.runloop.route.GraphHopperClient.RouteStartNotFoundException;
import com.runloop.route.LoopRouteService.LoopCandidate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;

/**
 * LoopRouteService with a fake GraphHopperClient (Mockito): no Spring, no GraphHopper.
 * Each test programs what every seed answers, including failures that are hard to cause for real.
 */
class LoopRouteServiceTest {

	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);
	private static final double LON = -87.6189;
	private static final double LAT = 41.8757;
	private static final double TARGET = 4828;
	private static final int SEEDS = 6;

	private GraphHopperClient client;
	private LoopRouteService service;

	@BeforeEach
	void setUp() {
		client = mock(GraphHopperClient.class);
		service = new LoopRouteService(client, SEEDS);
	}

	/** A distinct little loop for each id, so different seeds really return different routes. */
	private static LineString loop(int id) {
		double dx = id * 0.001;
		return GPS.createLineString(new Coordinate[] {
				new Coordinate(LON, LAT), new Coordinate(LON - dx - 0.001, LAT + 0.001), new Coordinate(LON, LAT) });
	}

	private void seedReturns(long seed, double distanceM, LineString route) {
		when(client.roundTrip(LON, LAT, TARGET, seed)).thenReturn(new RoundTrip(distanceM, route));
	}

	private void seedThrows(long seed, RuntimeException e) {
		when(client.roundTrip(LON, LAT, TARGET, seed)).thenThrow(e);
	}

	private static List<Long> seedsOf(List<LoopCandidate> candidates) {
		return candidates.stream().map(LoopCandidate::seed).toList();
	}

	private static GraphHopperUnavailableException unavailable() {
		return new GraphHopperUnavailableException("GraphHopper is unreachable", null);
	}

	@Test
	void picksTheThreeClosestInOrder() {
		// Real spread from Grant Park (ADR 0015): far over, far under, close under, ...
		seedReturns(0, 6982, loop(0)); // off by 2154
		seedReturns(1, 3004, loop(1)); // off by 1824
		seedReturns(2, 4520, loop(2)); // off by 308
		seedReturns(3, 4465, loop(3)); // off by 363
		seedReturns(4, 779, loop(4));  // off by 4049
		seedReturns(5, 5100, loop(5)); // off by 272

		List<LoopCandidate> result = service.loops(LON, LAT, TARGET);

		assertEquals(List.of(5L, 2L, 3L), seedsOf(result));
		assertEquals(5100, result.get(0).distanceM());
	}

	@Test
	void removesDuplicateRoutesKeepingTheLowerSeed() {
		LineString same = loop(9);
		seedReturns(0, 4123, same);
		seedReturns(1, 4123, loop(9)); // equal points, different object: still a duplicate
		seedReturns(2, 4123, same);
		seedReturns(3, 6998, loop(3));
		seedReturns(4, 2000, loop(4));
		seedReturns(5, 9000, loop(5));

		List<LoopCandidate> result = service.loops(LON, LAT, TARGET);

		assertEquals(List.of(0L, 3L, 4L), seedsOf(result));
	}

	@Test
	void partialFailureReturnsTheSuccesses() {
		seedThrows(0, unavailable());
		seedThrows(1, unavailable());
		seedReturns(2, 4520, loop(2));
		seedReturns(3, 4465, loop(3));
		seedReturns(4, 779, loop(4));
		seedReturns(5, 6982, loop(5));

		List<LoopCandidate> result = service.loops(LON, LAT, TARGET);

		assertEquals(List.of(2L, 3L, 5L), seedsOf(result));
	}

	@Test
	void startNotFoundPropagates() {
		RouteStartNotFoundException notFound = new RouteStartNotFoundException("Cannot find point 0", null);
		for (long seed = 0; seed < SEEDS; seed++) {
			seedReturns(seed, 4828, loop((int) seed));
		}
		seedThrows(3, notFound);

		RouteStartNotFoundException thrown =
				assertThrows(RouteStartNotFoundException.class, () -> service.loops(LON, LAT, TARGET));
		assertSame(notFound, thrown); // the client's own exception, not a wrapper
	}

	@Test
	void allUnavailableThrowsUnavailable() {
		when(client.roundTrip(eq(LON), eq(LAT), anyDouble(), anyLong())).thenThrow(unavailable());

		GraphHopperUnavailableException thrown =
				assertThrows(GraphHopperUnavailableException.class, () -> service.loops(LON, LAT, TARGET));
		assertTrue(thrown.getMessage().contains("All 6"));
	}

	@Test
	void requestsEverySeedOnce() {
		for (long seed = 0; seed < SEEDS; seed++) {
			seedReturns(seed, 4000 + seed, loop((int) seed));
		}

		service.loops(LON, LAT, TARGET);

		for (long seed = 0; seed < SEEDS; seed++) {
			verify(client, times(1)).roundTrip(LON, LAT, TARGET, seed);
		}
	}

	@Test
	void requestsRunInParallel() {
		// Each fake call waits until all 6 have started. Run one after another, the first call
		// would wait its full 2 s and fail; only parallel calls all get through.
		CountDownLatch allStarted = new CountDownLatch(SEEDS);
		when(client.roundTrip(eq(LON), eq(LAT), anyDouble(), anyLong())).thenAnswer(call -> {
			allStarted.countDown();
			if (!allStarted.await(2, TimeUnit.SECONDS)) {
				throw new AssertionError("seed " + call.getArgument(3) + " ran alone: requests are not parallel");
			}
			long seed = call.getArgument(3);
			return new RoundTrip(4000 + seed, loop((int) seed));
		});

		List<LoopCandidate> result = service.loops(LON, LAT, TARGET);

		assertEquals(LoopRouteService.MAX_CANDIDATES, result.size());
	}
}
