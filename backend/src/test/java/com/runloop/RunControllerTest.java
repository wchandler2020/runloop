package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.closeTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.runloop.run.Run;
import com.runloop.run.RunRepository;
import com.runloop.user.UserRepository;
import java.util.List;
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
}
