package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.closeTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.runloop.run.Run;
import com.runloop.run.RunRepository;
import com.runloop.user.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * POST /api/runs end to end: bearer token, validation, RunService, real PostGIS.
 * Lives in com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RunControllerTest {

	// ~1 km due north near Central Park, GeoJSON order [lon, lat]
	private static final String ONE_KM = "[[-73.9665,40.7812],[-73.9665,40.7902]]";
	private static final String START = "2026-12-01T07:00:00Z";
	private static final String TEN_MIN_LATER = "2026-12-01T07:10:00Z";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RunRepository runRepository;

	@BeforeEach
	void cleanUsers() {
		userRepository.deleteAll(); // ON DELETE CASCADE empties runs as well
	}

	/** Registers a user, logs in through the real endpoint, and returns the access token. */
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

	private static String runJson(String startedAt, String endedAt, String points) {
		return """
				{"startedAt":"%s","endedAt":"%s","points":%s}""".formatted(startedAt, endedAt, points);
	}

	private ResultActions upload(String token, String json) throws Exception {
		return mockMvc.perform(post("/api/runs")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content(json));
	}

	private UUID userId(String email) {
		return userRepository.findByEmail(email).orElseThrow().getId();
	}

	@Test
	void validUploadReturns201WithDistanceAndDuration() throws Exception {
		String token = registerAndLogin("will@x.com");

		upload(token, runJson(START, TEN_MIN_LATER, ONE_KM))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").exists())
			.andExpect(jsonPath("$.distanceM").value(closeTo(1000.0, 5.0)))
			.andExpect(jsonPath("$.durationSeconds").value(600));
	}

	@Test
	void noTokenReturns401() throws Exception {
		mockMvc.perform(post("/api/runs").contentType(MediaType.APPLICATION_JSON)
				.content(runJson(START, TEN_MIN_LATER, ONE_KM)))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void onePointReturns400() throws Exception {
		String token = registerAndLogin("will@x.com");

		upload(token, runJson(START, TEN_MIN_LATER, "[[-73.9665,40.7812]]"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.points").exists());
	}

	@Test
	void latitudeOutOfRangeReturns400NamingThePoint() throws Exception {
		String token = registerAndLogin("will@x.com");

		upload(token, runJson(START, TEN_MIN_LATER, "[[-73.9665,91.0],[-73.9665,40.7902]]"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors['points[0].lat']").exists());
	}

	@Test
	void endedBeforeStartedReturns400() throws Exception {
		String token = registerAndLogin("will@x.com");

		upload(token, runJson(TEN_MIN_LATER, START, ONE_KM))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.endedAfterStarted").exists());
	}

	@Test
	void runBelongsToTokenUserEvenIfBodyNamesAnother() throws Exception {
		String token = registerAndLogin("will@x.com");
		registerAndLogin("victim@x.com");
		UUID victimId = userId("victim@x.com");

		// Same run, plus an attempt to record it for the victim
		String json = """
				{"userId":"%s","startedAt":"%s","endedAt":"%s","points":%s}"""
			.formatted(victimId, START, TEN_MIN_LATER, ONE_KM);
		upload(token, json).andExpect(status().isCreated());

		List<Run> willsRuns = runRepository.findByUserIdOrderByStartedAtDesc(userId("will@x.com"));
		assertEquals(1, willsRuns.size());
		assertTrue(runRepository.findByUserIdOrderByStartedAtDesc(victimId).isEmpty());
	}

	@Test
	void validTokenForDeletedUserReturns401() throws Exception {
		String token = registerAndLogin("will@x.com");
		userRepository.deleteAll();

		// Token still passes the filter; the runs_user_id_fkey violation becomes 401
		upload(token, runJson(START, TEN_MIN_LATER, ONE_KM))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.detail").value("User no longer exists"));
	}

	// ---- Reading runs back (GET /api/runs, GET /api/runs/{id}) ----

	/** Uploads a ~1 km run starting at startedAt (10 minutes long) and returns its id. */
	private String uploadRun(String token, String startedAt) throws Exception {
		String endedAt = java.time.Instant.parse(startedAt).plusSeconds(600).toString();
		String body = upload(token, runJson(startedAt, endedAt, ONE_KM))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.id");
	}

	private ResultActions getAs(String token, String path) throws Exception {
		return mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	@Test
	void listReturnsOnlyMyRunsNewestFirst() throws Exception {
		String will = registerAndLogin("will@x.com");
		String other = registerAndLogin("other@x.com");
		String older = uploadRun(will, "2026-12-01T07:00:00Z");
		String newer = uploadRun(will, "2026-12-02T07:00:00Z");
		uploadRun(other, "2026-12-03T07:00:00Z"); // newest of all, but not mine

		getAs(will, "/api/runs")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].id").value(newer))
			.andExpect(jsonPath("$.items[1].id").value(older))
			.andExpect(jsonPath("$.items[0].distanceM").value(closeTo(1000.0, 5.0)))
			.andExpect(jsonPath("$.items[0].durationSeconds").value(600))
			.andExpect(jsonPath("$.items[0].route").doesNotExist()) // summaries never carry the route
			.andExpect(jsonPath("$.page").value(0))
			.andExpect(jsonPath("$.size").value(20))
			.andExpect(jsonPath("$.hasNext").value(false));
	}

	@Test
	void otherUsersRunReturns404SameAsRandomId() throws Exception {
		String will = registerAndLogin("will@x.com");
		String other = registerAndLogin("other@x.com");
		String othersRun = uploadRun(other, START);

		Map<String, Object> forOthersRun = problemWithoutInstance(getAs(will, "/api/runs/" + othersRun));
		Map<String, Object> forRandomId = problemWithoutInstance(getAs(will, "/api/runs/" + UUID.randomUUID()));

		assertEquals(404, forOthersRun.get("status"));
		assertEquals(forRandomId, forOthersRun); // nothing tells "exists, not yours" from "doesn't exist"
	}

	/** The 404 body minus "instance", which is the request path and so differs by id. */
	private static Map<String, Object> problemWithoutInstance(ResultActions result) throws Exception {
		String body = result.andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
		Map<String, Object> problem = JsonPath.read(body, "$");
		problem.remove("instance");
		return problem;
	}

	@Test
	void detailHasRouteAsGeoJsonWithLongitudeFirst() throws Exception {
		String will = registerAndLogin("will@x.com");
		String id = uploadRun(will, START);

		getAs(will, "/api/runs/" + id)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.distanceM").value(closeTo(1000.0, 5.0)))
			.andExpect(jsonPath("$.route.type").value("LineString"))
			.andExpect(jsonPath("$.route.coordinates.length()").value(2))
			.andExpect(jsonPath("$.route.coordinates[0][0]").value(-73.9665)) // longitude first
			.andExpect(jsonPath("$.route.coordinates[0][1]").value(40.7812))
			.andExpect(jsonPath("$.route.coordinates[1][1]").value(40.7902));
	}

	@Test
	void pageSizeAboveMaxIsCapped() throws Exception {
		String will = registerAndLogin("will@x.com");

		getAs(will, "/api/runs?size=500")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.size").value(100));
	}

	@Test
	void negativePageReturns400() throws Exception {
		String will = registerAndLogin("will@x.com");

		getAs(will, "/api/runs?page=-1").andExpect(status().isBadRequest());
	}

	@Test
	void malformedIdReturns400() throws Exception {
		String will = registerAndLogin("will@x.com");

		getAs(will, "/api/runs/not-a-uuid").andExpect(status().isBadRequest());
	}

	@Test
	void readsWithoutTokenReturn401() throws Exception {
		mockMvc.perform(get("/api/runs")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/runs/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
	}
}
