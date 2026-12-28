package com.runloop.route;

import com.runloop.route.GraphHopperClient.GraphHopperUnavailableException;
import com.runloop.route.GraphHopperClient.RoundTrip;
import com.runloop.route.GraphHopperClient.RouteStartNotFoundException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.locationtech.jts.geom.LineString;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Turns "a loop of about X metres from here" into a short list of good options.
 *
 * GraphHopper gives one loop per seed, often far from the target (ADR 0015). How many seeds
 * to try, what counts as the same loop, which loops are best and what a partial failure means
 * are Runloop's decisions, so they live here, not in GraphHopperClient.
 */
@Service
public class LoopRouteService {

	/** How many loops a search returns at most. */
	static final int MAX_CANDIDATES = 3;

	private final GraphHopperClient client;
	private final int seeds;

	public LoopRouteService(GraphHopperClient client, @Value("${route.loop.seeds}") int seeds) {
		if (seeds < 1) {
			throw new IllegalArgumentException("route.loop.seeds must be at least 1, was " + seeds);
		}
		this.client = client;
		this.seeds = seeds;
	}

	/** One loop option. route is SRID 4326, x = longitude, and starts and ends at the start point. */
	public record LoopCandidate(long seed, double distanceM, LineString route) {
	}

	/**
	 * Up to MAX_CANDIDATES distinct loops from (lon, lat), closest to targetDistanceM first.
	 *
	 * @throws RouteStartNotFoundException if GraphHopper can't route from the start point
	 * @throws GraphHopperUnavailableException if no seed got an answer
	 */
	public List<LoopCandidate> loops(double lon, double lat, double targetDistanceM) {
		List<LoopCandidate> successes = new ArrayList<>();
		GraphHopperUnavailableException firstFailure = null;

		// One virtual thread per seed: all requests are in flight at once, so the search takes
		// about as long as the slowest seed (each bounded by the client's read timeout).
		// close() at the end of the try waits for every task, even when we leave early.
		try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<RoundTrip>> futures = new ArrayList<>();
			for (int i = 0; i < seeds; i++) {
				long seed = i;
				futures.add(executor.submit(() -> client.roundTrip(lon, lat, targetDistanceM, seed)));
			}

			for (int seed = 0; seed < seeds; seed++) {
				try {
					RoundTrip trip = futures.get(seed).get();
					successes.add(new LoopCandidate(seed, trip.distanceM(), trip.route()));
				} catch (ExecutionException e) {
					switch (e.getCause()) {
						// Same start point for every seed: retrying other seeds can't help
						case RouteStartNotFoundException notFound -> throw notFound;
						// One seed failing is fine as long as another one answered
						case GraphHopperUnavailableException unavailable -> {
							if (firstFailure == null) {
								firstFailure = unavailable;
							}
						}
						case RuntimeException bug -> throw bug;
						case Error error -> throw error;
						default -> throw new IllegalStateException(e.getCause());
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt(); // keep the interrupt visible to our caller
					throw new GraphHopperUnavailableException("Interrupted while waiting for GraphHopper", e);
				}
			}
		}

		if (successes.isEmpty()) {
			throw new GraphHopperUnavailableException("All " + seeds + " round-trip requests failed", firstFailure);
		}
		return rankAndDedupe(successes, targetDistanceM);
	}

	/**
	 * The loops to offer: closest to the target first (ties: lower seed), a loop with exactly
	 * the same points as one already chosen left out, at most MAX_CANDIDATES.
	 */
	static List<LoopCandidate> rankAndDedupe(List<LoopCandidate> successes, double targetDistanceM) {
		List<LoopCandidate> sorted = successes.stream()
				.sorted(Comparator.comparingDouble((LoopCandidate c) -> Math.abs(c.distanceM() - targetDistanceM))
						.thenComparingLong(LoopCandidate::seed))
				.toList();

		List<LoopCandidate> kept = new ArrayList<>();
		for (LoopCandidate c : sorted) {
			if (kept.size() == MAX_CANDIDATES) {
				break;
			}
			boolean duplicate = kept.stream().anyMatch(k -> k.route().equalsExact(c.route()));
			if (!duplicate) {
				kept.add(c);
			}
		}
		return List.copyOf(kept);
	}
}
