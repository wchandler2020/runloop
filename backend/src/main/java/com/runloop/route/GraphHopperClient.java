package com.runloop.route;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Asks the local GraphHopper (ADR 0015) for foot round trips.
 *
 * Everything outside this class uses longitude, latitude. GraphHopper's request is the one
 * exception (point=lat,lon), and only this class writes it.
 */
@Component
public class GraphHopperClient {

	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	/** GraphHopper's exception names (hints[].details) for a start point it can't use. */
	static final Set<String> POINT_ERRORS = Set.of(
			"com.graphhopper.util.exceptions.PointNotFoundException",     // no path near the point
			"com.graphhopper.util.exceptions.PointOutOfBoundsException"); // outside the imported map

	private final RestClient restClient;

	/** Used by Spring: a RestClient over java.net.http with our timeouts (no extra dependency). */
	@Autowired
	public GraphHopperClient(@Value("${graphhopper.base-url}") String baseUrl,
			@Value("${graphhopper.connect-timeout}") Duration connectTimeout,
			@Value("${graphhopper.read-timeout}") Duration readTimeout) {
		this(RestClient.builder().requestFactory(requestFactory(connectTimeout, readTimeout)), baseUrl);
	}

	/** Used by tests, which bind a MockRestServiceServer to the builder first. */
	GraphHopperClient(RestClient.Builder builder, String baseUrl) {
		this.restClient = builder.baseUrl(baseUrl).build();
	}

	private static JdkClientHttpRequestFactory requestFactory(Duration connectTimeout, Duration readTimeout) {
		HttpClient httpClient = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)     // waiting for GraphHopper to accept the connection
			.version(HttpClient.Version.HTTP_1_1)
			.build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
		factory.setReadTimeout(readTimeout);    // waiting for the answer
		return factory;
	}

	/** A loop that starts and ends at the requested point. route is SRID 4326, x = longitude. */
	public record RoundTrip(double distanceM, LineString route) {
	}

	/**
	 * A foot round trip of roughly distanceM metres from (lon, lat). The real distance can be
	 * far off the target (ADR 0015); seed picks a different loop from the same start.
	 *
	 * @throws RouteStartNotFoundException if GraphHopper can't route from that point
	 * @throws GraphHopperUnavailableException if GraphHopper is down, slow or failing
	 */
	public RoundTrip roundTrip(double lon, double lat, double distanceM, long seed) {
		// The one place lat comes first: GraphHopper's point parameter is "lat,lon"
		String point = plain(lat) + "," + plain(lon);
		try {
			GhResponse response = restClient.get()
				.uri(uri -> uri.path("/route")
					.queryParam("profile", "foot")
					.queryParam("algorithm", "round_trip")
					.queryParam("point", point)
					.queryParam("round_trip.distance", Math.round(distanceM))
					.queryParam("round_trip.seed", seed)
					.queryParam("points_encoded", false) // GeoJSON coordinates, not a compressed string
					.queryParam("instructions", false)   // no turn-by-turn text: a smaller answer
					.build())
				.retrieve()
				.body(GhResponse.class);
			return toRoundTrip(response);
		} catch (HttpClientErrorException.BadRequest e) {
			throw classifyBadRequest(e);
		} catch (HttpServerErrorException e) {
			throw new GraphHopperUnavailableException("GraphHopper failed with " + e.getStatusCode(), e);
		} catch (ResourceAccessException e) {
			// Connection refused, connect timeout or read timeout
			throw new GraphHopperUnavailableException("GraphHopper is unreachable: " + e.getMessage(), e);
		}
	}

	/**
	 * A 400 means either "can't route from this point" (the caller's input) or a bad parameter
	 * (our bug). Returns the exception to throw.
	 */
	static RuntimeException classifyBadRequest(HttpClientErrorException.BadRequest e) {
		GhError error = e.getResponseBodyAs(GhError.class);
		if (error != null && error.hints() != null) {
			for (GhHint hint : error.hints()) {
				if (hint.details() != null && POINT_ERRORS.contains(hint.details())) {
					return new RouteStartNotFoundException(error.message(), e);
				}
			}
		}
		return e;
	}

	private static RoundTrip toRoundTrip(GhResponse response) {
		if (response == null || response.paths() == null || response.paths().isEmpty()) {
			throw new GraphHopperUnavailableException("GraphHopper answered without a route", null);
		}
		GhPath path = response.paths().get(0);
		// GraphHopper's GeoJSON is [lon, lat], the same order as JTS (x, y): no swap
		Coordinate[] coordinates = path.points().coordinates().stream()
			.map(p -> new Coordinate(p[0], p[1]))
			.toArray(Coordinate[]::new);
		return new RoundTrip(path.distance(), GPS.createLineString(coordinates));
	}

	/** 41.8757, not 4.18757E1: Double.toString switches to scientific notation for small values. */
	private static String plain(double value) {
		return BigDecimal.valueOf(value).toPlainString();
	}

	// ---- GraphHopper's JSON, only the fields we read ----

	@JsonIgnoreProperties(ignoreUnknown = true)
	record GhResponse(List<GhPath> paths) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record GhPath(double distance, GhPoints points) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record GhPoints(List<double[]> coordinates) {
	}

	/** Body of a GraphHopper 400, e.g. {"message":"Cannot find point 0: ...","hints":[{"details":"..."}]}. */
	@JsonIgnoreProperties(ignoreUnknown = true)
	record GhError(String message, List<GhHint> hints) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record GhHint(String message, String details) {
	}

	// ---- What callers catch ----

	/** GraphHopper can't route from the start point (no path nearby, or outside the map). Maps to 400. */
	public static class RouteStartNotFoundException extends RuntimeException {

		public RouteStartNotFoundException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	/** GraphHopper is down, too slow, or failing. Not the caller's fault; maps to 503. */
	public static class GraphHopperUnavailableException extends RuntimeException {

		public GraphHopperUnavailableException(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
