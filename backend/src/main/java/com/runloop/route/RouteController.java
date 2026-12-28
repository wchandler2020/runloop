package com.runloop.route;

import com.runloop.geo.GeoJsonLineString;
import com.runloop.route.LoopRouteService.LoopCandidate;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Loop route suggestions. Needs a bearer token (deny by default in SecurityConfig).
 * Errors from the route search become ProblemDetails in GlobalExceptionHandler:
 * start point not routable -> 400, GraphHopper unavailable -> 503.
 */
@RestController
@RequestMapping("/api/routes")
public class RouteController {

	/** 3 miles, the default loop length. */
	static final String DEFAULT_DISTANCE_M = "4828";

	private final LoopRouteService loopRouteService;

	public RouteController(LoopRouteService loopRouteService) {
		this.loopRouteService = loopRouteService;
	}

	/** GET /api/routes/loop: up to 3 loops, closest to the target distance first. */
	public record LoopResponse(double targetDistanceM, List<Candidate> candidates) {
	}

	/** One loop option; route is GeoJSON, [lon, lat] like every route we send. */
	public record Candidate(long seed, double distanceM, GeoJsonLineString route) {

		static Candidate from(LoopCandidate c) {
			return new Candidate(c.seed(), c.distanceM(), GeoJsonLineString.from(c.route()));
		}
	}

	/**
	 * Constraints on plain parameters are checked by Spring MVC's method validation; failures
	 * become a 400 with an errors map (GlobalExceptionHandler). 1 km to a marathon (42,195 m).
	 */
	@GetMapping("/loop")
	public LoopResponse loop(
			@RequestParam @DecimalMin("-90") @DecimalMax("90") double lat,
			@RequestParam @DecimalMin("-180") @DecimalMax("180") double lon,
			@RequestParam(defaultValue = DEFAULT_DISTANCE_M) @DecimalMin("1000") @DecimalMax("42195") double distanceM) {
		// The query reads lat first (how people write coordinates); everything inside
		// the app takes (lon, lat), so the order flips here, deliberately.
		List<Candidate> candidates = loopRouteService.loops(lon, lat, distanceM).stream()
			.map(Candidate::from)
			.toList();
		return new LoopResponse(distanceM, candidates);
	}
}
