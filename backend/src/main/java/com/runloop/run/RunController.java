package com.runloop.run;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.locationtech.jts.geom.Coordinate;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP side of runs. Only reachable with a valid bearer token (SecurityConfig).
 * The owner of a run is always the token's user; the body has no say in it.
 */
@RestController
@RequestMapping("/api/runs")
public class RunController {

	// GPS records about once a second: 20,000 points is ~5.5 hours, ~800 KB of JSON
	static final int MAX_POINTS = 20_000;

	private final RunService runService;

	public RunController(RunService runService) {
		this.runService = runService;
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
}
