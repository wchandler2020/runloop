package com.runloop.run;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.LineString;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * HTTP side of runs. Only reachable with a valid bearer token (SecurityConfig).
 * The owner of a run is always the token's user; the body has no say in it.
 */
@RestController
@RequestMapping("/api/runs")
public class RunController {

	// GPS records about once a second: 20,000 points is ~5.5 hours, ~800 KB of JSON
	static final int MAX_POINTS = 20_000;

	static final int DEFAULT_PAGE_SIZE = 20;
	static final int MAX_PAGE_SIZE = 100;

	// Newest first; id breaks ties so two runs with the same start never swap between pages
	private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id"));

	private final RunService runService;
	private final RunRepository runRepository;

	public RunController(RunService runService, RunRepository runRepository) {
		this.runService = runService;
		this.runRepository = runRepository;
	}

	/**
	 * Body of POST /api/runs. Has no userId field on purpose: a userId in the JSON
	 * has nowhere to go, so a client can't record runs for someone else.
	 */
	public record CreateRunRequest(
			@NotNull Instant startedAt,
			@NotNull Instant endedAt,
			@NotNull @Size(min = 2, max = MAX_POINTS) List<@NotNull @Valid Position> points) {

		/** Reported as errors.endedAfterStarted; a 400 here instead of the DB CHECK's 500. */
		@AssertTrue(message = "endedAt must be after startedAt")
		public boolean isEndedAfterStarted() {
			return startedAt == null || endedAt == null || endedAt.isAfter(startedAt);
		}
	}

	/** One GPS point, sent as a GeoJSON position: [longitude, latitude]. */
	@JsonFormat(shape = JsonFormat.Shape.ARRAY)
	public record Position(
			@NotNull @DecimalMin("-180") @DecimalMax("180") Double lon,
			@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat) {
	}

	/** What clients see of a saved run. distanceM is computed by Postgres from the route. */
	public record RunResponse(UUID id, Instant startedAt, Instant endedAt, double distanceM, long durationSeconds) {

		static RunResponse from(Run run) {
			return new RunResponse(run.getId(), run.getStartedAt(), run.getEndedAt(), run.getDistanceM(),
					Duration.between(run.getStartedAt(), run.getEndedAt()).toSeconds());
		}

		static RunResponse from(RunRepository.RunSummary run) {
			return new RunResponse(run.getId(), run.getStartedAt(), run.getEndedAt(), run.getDistanceM(),
					Duration.between(run.getStartedAt(), run.getEndedAt()).toSeconds());
		}
	}

	/** One page of GET /api/runs. hasNext instead of a total: no COUNT query per request. */
	public record RunPage(List<RunResponse> items, int page, int size, boolean hasNext) {

		static RunPage from(Slice<RunRepository.RunSummary> slice) {
			return new RunPage(slice.map(RunResponse::from).getContent(), slice.getNumber(), slice.getSize(),
					slice.hasNext());
		}
	}

	/** GET /api/runs/{id}: the summary fields plus the route. */
	public record RunDetailResponse(UUID id, Instant startedAt, Instant endedAt, double distanceM,
			long durationSeconds, GeoJsonLineString route) {

		static RunDetailResponse from(Run run) {
			RunResponse summary = RunResponse.from(run);
			return new RunDetailResponse(summary.id(), summary.startedAt(), summary.endedAt(), summary.distanceM(),
					summary.durationSeconds(), GeoJsonLineString.from(run.getRoute()));
		}
	}

	/** A GeoJSON LineString geometry: {"type":"LineString","coordinates":[[lon, lat], ...]}. */
	public record GeoJsonLineString(String type, List<double[]> coordinates) {

		static GeoJsonLineString from(LineString route) {
			List<double[]> positions = new ArrayList<>();
			for (Coordinate c : route.getCoordinates()) {
				positions.add(new double[] { c.x, c.y });
			}
			return new GeoJsonLineString("LineString", positions);
		}
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public RunResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateRunRequest request) {
		UUID userId = UUID.fromString(jwt.getSubject()); // the only source of the owner

		// The one place JSON order meets JTS: GeoJSON [lon, lat] -> Coordinate(x = lon, y = lat)
		Coordinate[] path = request.points().stream()
			.map(p -> new Coordinate(p.lon(), p.lat()))
			.toArray(Coordinate[]::new);

		Run run = runService.record(userId, request.startedAt(), request.endedAt(), path);
		return RunResponse.from(run);
	}

	/** The caller's runs, newest first, without routes. A size above the maximum is lowered to it. */
	@GetMapping
	public RunPage list(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "" + DEFAULT_PAGE_SIZE) @Min(1) int size) {
		UUID userId = UUID.fromString(jwt.getSubject());
		PageRequest request = PageRequest.of(page, Math.min(size, MAX_PAGE_SIZE), NEWEST_FIRST);
		return RunPage.from(runRepository.findByUserId(userId, request));
	}

	/**
	 * One of the caller's runs, with its route. Another user's run gets the same 404 as
	 * a run that doesn't exist (not 403), so the response never confirms it exists.
	 * A malformed id is a 400 from GlobalExceptionHandler's base class (type mismatch).
	 */
	@GetMapping("/{id}")
	public RunDetailResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		UUID userId = UUID.fromString(jwt.getSubject());
		return runRepository.findByIdAndUserId(id, userId)
			.map(RunDetailResponse::from)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
	}
}
