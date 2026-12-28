package com.runloop;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.runloop.route.GraphHopperClient.GraphHopperUnavailableException;
import com.runloop.route.GraphHopperClient.RouteStartNotFoundException;
import com.runloop.route.LoopRouteService;
import com.runloop.route.LoopRouteService.LoopCandidate;
import com.runloop.user.UserRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * GET /api/routes/loop through the real app (security, validation, JSON, error handler),
 * with LoopRouteService replaced by a Mockito fake: no GraphHopper needed.
 * Lives in com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RouteControllerTest {

	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	// Grant Park, Chicago; the query writes lat first
	private static final double LAT = 41.8757;
	private static final double LON = -87.6189;
	private static final String GRANT_PARK = "/api/routes/loop?lat=41.8757&lon=-87.6189";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserRepository userRepository;

	@MockitoBean
	private LoopRouteService loopRouteService;

	@BeforeEach
	void cleanUsers() {
		userRepository.deleteAll();
	}

	private String registerAndLogin(String email) throws Exception {
		String credentials = """
				{"email":"%s","password":"password123","displayName":"Runner"}""".formatted(email);
		mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(credentials))
			.andExpect(status().isCreated());
		String body = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	private ResultActions getAs(String token, String path) throws Exception {
		return mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	private static LoopCandidate candidate(long seed, double distanceM) {
		LineString route = GPS.createLineString(new Coordinate[] {
				new Coordinate(LON, LAT), new Coordinate(LON - 0.01, LAT + 0.005), new Coordinate(LON, LAT) });
		return new LoopCandidate(seed, distanceM, route);
	}

	@Test
	void returnsCandidatesWithLongitudeFirstAndPassesLonLatToTheService() throws Exception {
		String token = registerAndLogin("will@x.com");
		when(loopRouteService.loops(LON, LAT, 4828)).thenReturn(List.of(candidate(5, 5100), candidate(2, 4520)));

		getAs(token, GRANT_PARK + "&distanceM=4828")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.targetDistanceM").value(4828.0))
			.andExpect(jsonPath("$.candidates.length()").value(2))
			.andExpect(jsonPath("$.candidates[0].seed").value(5))
			.andExpect(jsonPath("$.candidates[0].distanceM").value(5100.0))
			.andExpect(jsonPath("$.candidates[0].route.type").value("LineString"))
			.andExpect(jsonPath("$.candidates[0].route.coordinates[0][0]").value(LON)) // longitude first
			.andExpect(jsonPath("$.candidates[0].route.coordinates[0][1]").value(LAT))
			.andExpect(jsonPath("$.candidates[1].seed").value(2));

		verify(loopRouteService).loops(LON, LAT, 4828); // query lat,lon -> service (lon, lat)
	}

	@Test
	void distanceDefaultsToThreeMiles() throws Exception {
		String token = registerAndLogin("will@x.com");
		when(loopRouteService.loops(LON, LAT, 4828)).thenReturn(List.of(candidate(0, 4800)));

		getAs(token, GRANT_PARK)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.targetDistanceM").value(4828.0));

		verify(loopRouteService).loops(LON, LAT, 4828);
	}

	@Test
	void noTokenReturns401() throws Exception {
		mockMvc.perform(get(GRANT_PARK)).andExpect(status().isUnauthorized());

		verifyNoInteractions(loopRouteService);
	}

	@Test
	void latitudeOutOfRangeReturns400WithErrors() throws Exception {
		String token = registerAndLogin("will@x.com");

		getAs(token, "/api/routes/loop?lat=91&lon=-87.6189")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.lat").exists());

		verifyNoInteractions(loopRouteService);
	}

	@Test
	void distanceTooSmallReturns400WithErrors() throws Exception {
		String token = registerAndLogin("will@x.com");

		getAs(token, GRANT_PARK + "&distanceM=500")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.distanceM").exists());

		verifyNoInteractions(loopRouteService);
	}

	@Test
	void startNotFoundReturns400() throws Exception {
		String token = registerAndLogin("will@x.com");
		when(loopRouteService.loops(LON, LAT, 4828))
			.thenThrow(new RouteStartNotFoundException("Cannot find point 0: 41.8757,-87.6189", null));

		getAs(token, GRANT_PARK)
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("No route from this start point"));
	}

	@Test
	void unavailableReturns503() throws Exception {
		String token = registerAndLogin("will@x.com");
		when(loopRouteService.loops(anyDouble(), anyDouble(), anyDouble()))
			.thenThrow(new GraphHopperUnavailableException("All 6 round-trip requests failed", null));

		getAs(token, GRANT_PARK)
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.detail").value("Route service unavailable, try again"));
	}
}
