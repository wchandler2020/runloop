package com.runloop.route;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.runloop.route.GraphHopperClient.GraphHopperUnavailableException;
import com.runloop.route.GraphHopperClient.RoundTrip;
import com.runloop.route.GraphHopperClient.RouteStartNotFoundException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * GraphHopperClient against a fake server: no GraphHopper, no Spring context, no database.
 * MockRestServiceServer replaces the network under RestClient; each test says which request
 * to expect and what to answer.
 */
class GraphHopperClientTest {

	private static final String BASE = "http://graphhopper.test";

	// Grant Park, Chicago
	private static final double LON = -87.6189;
	private static final double LAT = 41.8757;

	// A real GraphHopper 11 answer (seed 2), trimmed to three points
	private static final String ROUND_TRIP = """
			{"hints":{"visited_nodes.sum":23714},"info":{"took":38},
			 "paths":[{"distance":4520.249,"time":3278026,"points_encoded":false,
			   "bbox":[-87.635098,41.85639,-87.618554,41.875254],
			   "points":{"type":"LineString","coordinates":
			     [[-87.618885,41.875248],[-87.618554,41.875254],[-87.618885,41.875248]]}}]}""";

	// Real GraphHopper 11 error bodies
	private static final String POINT_NOT_FOUND = """
			{"message":"Cannot find point 0: 41.9,-87.4","hints":[{"message":"Cannot find point 0: 41.9,-87.4",
			 "details":"com.graphhopper.util.exceptions.PointNotFoundException","point_index":0}]}""";
	private static final String POINT_OUT_OF_BOUNDS = """
			{"message":"Point 0 is out of bounds: 48.8566,2.3522","hints":[{"message":"Point 0 is out of bounds",
			 "details":"com.graphhopper.util.exceptions.PointOutOfBoundsException","point_index":0}]}""";
	private static final String BAD_PARAMETER = """
			{"message":"The requested profile 'fot' does not exist","hints":[{"message":"The requested profile 'fot' does not exist",
			 "details":"java.lang.IllegalArgumentException"}]}""";

	private MockRestServiceServer server;
	private GraphHopperClient client;

	@BeforeEach
	void setUp() {
		RestClient.Builder builder = RestClient.builder();
		server = MockRestServiceServer.bindTo(builder).build(); // must bind before the client builds
		client = new GraphHopperClient(builder, BASE);
	}

	@Test
	void requestPutsLatitudeFirstInPoint() {
		server.expect(requestTo(startsWith(BASE + "/route?")))
			.andExpect(method(HttpMethod.GET))
			.andExpect(queryParam("point", "41.8757,-87.6189")) // lat,lon: GraphHopper's order
			.andExpect(queryParam("profile", "foot"))
			.andExpect(queryParam("algorithm", "round_trip"))
			.andExpect(queryParam("round_trip.distance", "4828"))
			.andExpect(queryParam("round_trip.seed", "7"))
			.andExpect(queryParam("points_encoded", "false"))
			.andRespond(withSuccess(ROUND_TRIP, MediaType.APPLICATION_JSON));

		client.roundTrip(LON, LAT, 4828, 7);

		server.verify();
	}

	@Test
	void responseMapsToDistanceAndLonLatRoute() {
		server.expect(requestTo(startsWith(BASE))).andRespond(withSuccess(ROUND_TRIP, MediaType.APPLICATION_JSON));

		RoundTrip trip = client.roundTrip(LON, LAT, 4828, 2);

		assertEquals(4520.249, trip.distanceM(), 1e-9);
		assertEquals(4326, trip.route().getSRID());
		assertEquals(3, trip.route().getNumPoints());
		Coordinate first = trip.route().getCoordinateN(0);
		assertEquals(-87.618885, first.x, 1e-9); // x = longitude
		assertEquals(41.875248, first.y, 1e-9);  // y = latitude
		assertEquals(first, trip.route().getCoordinateN(2)); // a loop: ends where it starts
	}

	@Test
	void pointNotFoundBecomesRouteStartNotFound() {
		server.expect(requestTo(startsWith(BASE)))
			.andRespond(withBadRequest().body(POINT_NOT_FOUND).contentType(MediaType.APPLICATION_JSON));

		assertThrows(RouteStartNotFoundException.class, () -> client.roundTrip(-87.4, 41.9, 4828, 0));
	}

	@Test
	void pointOutOfBoundsBecomesRouteStartNotFound() {
		server.expect(requestTo(startsWith(BASE)))
			.andRespond(withBadRequest().body(POINT_OUT_OF_BOUNDS).contentType(MediaType.APPLICATION_JSON));

		assertThrows(RouteStartNotFoundException.class, () -> client.roundTrip(2.3522, 48.8566, 4828, 0));
	}

	@Test
	void otherBadRequestIsNotBlamedOnTheStartPoint() {
		server.expect(requestTo(startsWith(BASE)))
			.andRespond(withBadRequest().body(BAD_PARAMETER).contentType(MediaType.APPLICATION_JSON));

		RuntimeException e = assertThrows(RuntimeException.class, () -> client.roundTrip(LON, LAT, 4828, 0));
		assertFalse(e instanceof RouteStartNotFoundException, "a bad parameter is our bug, not the caller's");
		assertFalse(e instanceof GraphHopperUnavailableException);
	}

	@Test
	void timeoutBecomesUnavailable() {
		server.expect(requestTo(startsWith(BASE))).andRespond(withException(new SocketTimeoutException("read timed out")));

		assertThrows(GraphHopperUnavailableException.class, () -> client.roundTrip(LON, LAT, 4828, 0));
	}

	@Test
	void connectionRefusedBecomesUnavailable() {
		server.expect(requestTo(startsWith(BASE))).andRespond(withException(new ConnectException("Connection refused")));

		assertThrows(GraphHopperUnavailableException.class, () -> client.roundTrip(LON, LAT, 4828, 0));
	}

	@Test
	void serverErrorBecomesUnavailable() {
		server.expect(requestTo(startsWith(BASE))).andRespond(withServiceUnavailable());

		assertThrows(GraphHopperUnavailableException.class, () -> client.roundTrip(LON, LAT, 4828, 0));
	}

	@Test
	void realClientWithNothingListeningBecomesUnavailable() {
		// The production constructor and request factory, against a port where nothing listens
		GraphHopperClient real = new GraphHopperClient("http://localhost:1", Duration.ofSeconds(2), Duration.ofSeconds(5));

		assertThrows(GraphHopperUnavailableException.class, () -> real.roundTrip(LON, LAT, 4828, 0));
	}
}
