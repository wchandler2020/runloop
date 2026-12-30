package com.runloop;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.runloop.group.InviteCodes;
import com.runloop.group.LeaderboardWeek;
import com.runloop.group.LeaderboardWeek.Range;
import com.runloop.group.LeaderboardWeek.Which;
import com.runloop.run.Run;
import com.runloop.run.RunRepository;
import com.runloop.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * /api/groups end to end: real tokens, validation, GroupService, real Postgres.
 * Lives in com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class GroupControllerTest {

	private static final String CODE_PATTERN = "^[" + InviteCodes.ALPHABET + "]{" + InviteCodes.LENGTH + "}$";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RunRepository runRepository;

	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	private String owner;
	private String friend;

	@BeforeEach
	void cleanAndLogIn() throws Exception {
		userRepository.deleteAll(); // ON DELETE CASCADE removes every group and membership too
		owner = registerAndLogin("owner@x.com", "Owner");
		friend = registerAndLogin("friend@x.com", "Friend");
	}

	private String registerAndLogin(String email, String displayName) throws Exception {
		String credentials = """
				{"email":"%s","password":"password123","displayName":"%s"}""".formatted(email, displayName);
		mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(credentials))
			.andExpect(status().isCreated());
		String body = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	private ResultActions postAs(String token, String path, String json) throws Exception {
		return mockMvc.perform(post(path)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content(json));
	}

	private ResultActions getAs(String token, String path) throws Exception {
		return mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	private ResultActions leaveAs(String token, String groupId) throws Exception {
		return mockMvc.perform(delete("/api/groups/" + groupId + "/members/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	/** Creates a group as this user; returns the response body. */
	private String createGroup(String token, String name) throws Exception {
		return postAs(token, "/api/groups", """
				{"name":"%s"}""".formatted(name))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
	}

	private ResultActions join(String token, String code) throws Exception {
		return postAs(token, "/api/groups/join", """
				{"code":"%s"}""".formatted(code));
	}

	@Test
	void everyEndpointNeedsAToken() throws Exception {
		mockMvc.perform(get("/api/groups")).andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/groups").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\"}"))
			.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/groups/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/groups/" + UUID.randomUUID() + "/leaderboard")).andExpect(status().isUnauthorized());
	}

	@Test
	void createReturns201WithACodeAndOwnerRole() throws Exception {
		postAs(owner, "/api/groups", "{\"name\":\"  Lakefront Crew  \"}")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").exists())
			.andExpect(jsonPath("$.name").value("Lakefront Crew"))
			.andExpect(jsonPath("$.inviteCode").value(matchesPattern(CODE_PATTERN)))
			.andExpect(jsonPath("$.myRole").value("OWNER"))
			.andExpect(jsonPath("$.createdAt").exists());
	}

	@Test
	void blankNameReturns400WithErrors() throws Exception {
		postAs(owner, "/api/groups", "{\"name\":\"   \"}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.name").exists());
	}

	@Test
	void joinByCodeThenUnknownCodeThenAgain() throws Exception {
		String created = createGroup(owner, "Lakefront Crew");
		String code = JsonPath.read(created, "$.inviteCode");
		String groupId = JsonPath.read(created, "$.id");

		join(friend, code.toLowerCase())
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(groupId))
			.andExpect(jsonPath("$.myRole").value("MEMBER"))
			.andExpect(jsonPath("$.inviteCode").value(code)); // every member sees the code

		join(friend, "NOPE2345")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("No group with this code"));

		join(friend, code)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Already a member"));
	}

	@Test
	void listShowsGroupsICreatedAndJoinedWithMyRole() throws Exception {
		createGroup(friend, "Morning Loop");
		String code = JsonPath.read(createGroup(friend, "Lakefront Crew"), "$.inviteCode");
		join(owner, code).andExpect(status().isOk());
		createGroup(owner, "Zeta Runners");

		getAs(owner, "/api/groups")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(2)) // not "Morning Loop": owner isn't in it
			.andExpect(jsonPath("$[0].name").value("Lakefront Crew"))
			.andExpect(jsonPath("$[0].myRole").value("MEMBER"))
			.andExpect(jsonPath("$[1].name").value("Zeta Runners"))
			.andExpect(jsonPath("$[1].myRole").value("OWNER"));
	}

	@Test
	void detailsShowMembersByDisplayNameWithoutEmails() throws Exception {
		String created = createGroup(owner, "Lakefront Crew");
		join(friend, JsonPath.read(created, "$.inviteCode")).andExpect(status().isOk());
		String groupId = JsonPath.read(created, "$.id");

		String body = getAs(friend, "/api/groups/" + groupId)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.group.name").value("Lakefront Crew"))
			.andExpect(jsonPath("$.group.myRole").value("MEMBER"))
			.andExpect(jsonPath("$.members.length()").value(2))
			.andExpect(jsonPath("$.members[0].displayName").value("Owner"))
			.andExpect(jsonPath("$.members[0].role").value("OWNER"))
			.andExpect(jsonPath("$.members[1].displayName").value("Friend"))
			.andReturn().getResponse().getContentAsString();

		assertFalse(body.contains("@x.com"), "no email may appear in the response: " + body);
		assertFalse(body.contains("email"), "no email field may appear in the response: " + body);
	}

	@Test
	void outsiderGets404WithTheSameBodyAsARandomId() throws Exception {
		String groupId = JsonPath.read(createGroup(owner, "Lakefront Crew"), "$.id");

		Map<String, Object> forRealGroup = problemWithoutInstance(getAs(friend, "/api/groups/" + groupId));
		Map<String, Object> forRandomId = problemWithoutInstance(getAs(friend, "/api/groups/" + UUID.randomUUID()));

		assertEquals(404, forRealGroup.get("status"));
		assertEquals(forRandomId, forRealGroup);
	}

	/** The 404 body minus "instance", which is the request path and so differs by id. */
	private static Map<String, Object> problemWithoutInstance(ResultActions result) throws Exception {
		String body = result.andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
		Map<String, Object> problem = JsonPath.read(body, "$");
		problem.remove("instance");
		return problem;
	}

	/** The token stays valid (no DB lookup, ADR 0011); only the account is gone. */
	private void deleteAccount(String email) {
		userRepository.delete(userRepository.findByEmail(email).orElseThrow());
	}

	@Test
	void createWithTokenOfDeletedUserReturns401() throws Exception {
		deleteAccount("owner@x.com");

		// The INSERT into run_groups violates run_groups_owner_id_fkey
		postAs(owner, "/api/groups", "{\"name\":\"Lakefront Crew\"}")
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.detail").value("User no longer exists"));
	}

	@Test
	void joinWithTokenOfDeletedUserReturns401() throws Exception {
		String code = JsonPath.read(createGroup(owner, "Lakefront Crew"), "$.inviteCode");
		deleteAccount("friend@x.com");

		// The code is found; the INSERT into group_members violates group_members_user_id_fkey
		join(friend, code)
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.detail").value("User no longer exists"));
	}

	@Test
	void malformedIdReturns400() throws Exception {
		getAs(owner, "/api/groups/not-a-uuid").andExpect(status().isBadRequest());
	}

	@Test
	void leaveReturns204AndTheGroupLeavesMyList() throws Exception {
		String created = createGroup(owner, "Lakefront Crew");
		join(friend, JsonPath.read(created, "$.inviteCode")).andExpect(status().isOk());
		String groupId = JsonPath.read(created, "$.id");

		leaveAs(friend, groupId).andExpect(status().isNoContent());

		getAs(friend, "/api/groups").andExpect(jsonPath("$.length()").value(0));
		getAs(friend, "/api/groups/" + groupId).andExpect(status().isNotFound());
		getAs(owner, "/api/groups/" + groupId).andExpect(jsonPath("$.members.length()").value(1));
	}

	@Test
	void ownerCannotLeave() throws Exception {
		String groupId = JsonPath.read(createGroup(owner, "Lakefront Crew"), "$.id");

		leaveAs(owner, groupId)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("The owner can't leave the group"));
	}

	@Test
	void leavingAGroupImNotInReturns404() throws Exception {
		String groupId = JsonPath.read(createGroup(owner, "Lakefront Crew"), "$.id");

		leaveAs(friend, groupId).andExpect(status().isNotFound());
		leaveAs(friend, UUID.randomUUID().toString()).andExpect(status().isNotFound());
	}

	// ---- leaderboard ----

	/** The real current or previous week, as the app computes it (real clock, Chicago). */
	private static Range realWeek(Which which) {
		return LeaderboardWeek.of(Clock.systemUTC(), ZoneId.of("America/Chicago"), which);
	}

	/** A ~1 km, 10-minute run for this account, saved directly (run upload is tested elsewhere). */
	private void runFor(String email, Instant startedAt) {
		UUID userId = userRepository.findByEmail(email).orElseThrow().getId();
		runRepository.save(new Run(userId, startedAt, startedAt.plus(Duration.ofMinutes(10)),
				GPS.createLineString(new Coordinate[] {
						new Coordinate(-73.9665, 40.7812), new Coordinate(-73.9665, 40.7902) })));
	}

	/** A group owned by owner with friend in it; returns its id. */
	private String groupWithFriend() throws Exception {
		String created = createGroup(owner, "Lakefront Crew");
		join(friend, JsonPath.read(created, "$.inviteCode")).andExpect(status().isOk());
		return JsonPath.read(created, "$.id");
	}

	@Test
	void leaderboardDefaultsToTheCurrentWeekWithoutEmails() throws Exception {
		String groupId = groupWithFriend();
		Range week = realWeek(Which.CURRENT);
		// One minute into the week: always inside it, whenever the test runs
		runFor("friend@x.com", week.start().plus(Duration.ofMinutes(1)));

		String body = getAs(owner, "/api/groups/" + groupId + "/leaderboard")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.timeZone").value("America/Chicago"))
			.andExpect(jsonPath("$.rows.length()").value(2))
			.andExpect(jsonPath("$.rows[0].rank").value(1))
			.andExpect(jsonPath("$.rows[0].displayName").value("Friend"))
			.andExpect(jsonPath("$.rows[0].runCount").value(1))
			.andExpect(jsonPath("$.rows[0].userId").exists())
			.andExpect(jsonPath("$.rows[1].rank").value(2))
			.andExpect(jsonPath("$.rows[1].displayName").value("Owner"))
			.andExpect(jsonPath("$.rows[1].runCount").value(0))
			.andExpect(jsonPath("$.rows[1].totalDistanceM").value(0.0))
			.andReturn().getResponse().getContentAsString();

		assertEquals(week.start(), Instant.parse(JsonPath.read(body, "$.weekStart")));
		assertEquals(week.end(), Instant.parse(JsonPath.read(body, "$.weekEnd")));
		double friendMetres = JsonPath.read(body, "$.rows[0].totalDistanceM");
		assertEquals(1000, friendMetres, 5);
		assertFalse(body.contains("@x.com"), "no email may appear in the response: " + body);
		assertFalse(body.contains("email"), "no email field may appear in the response: " + body);
	}

	@Test
	void weekParameterIgnoresCase() throws Exception {
		String groupId = groupWithFriend();
		Range previous = realWeek(Which.PREVIOUS);
		runFor("owner@x.com", previous.start().plus(Duration.ofDays(1))); // last week only

		for (String value : new String[] { "previous", "PREVIOUS", "Previous" }) {
			String body = getAs(friend, "/api/groups/" + groupId + "/leaderboard?week=" + value)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rows[0].displayName").value("Owner"))
				.andExpect(jsonPath("$.rows[0].runCount").value(1))
				.andReturn().getResponse().getContentAsString();
			assertEquals(previous.start(), Instant.parse(JsonPath.read(body, "$.weekStart")), value);
		}
		for (String value : new String[] { "current", "CURRENT" }) {
			getAs(friend, "/api/groups/" + groupId + "/leaderboard?week=" + value)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rows[0].runCount").value(0)); // last week's run isn't this week's
		}
	}

	@Test
	void unknownWeekReturns400EvenForOutsiders() throws Exception {
		String groupId = JsonPath.read(createGroup(owner, "Lakefront Crew"), "$.id");

		for (String value : new String[] { "bogus", "next", "currentt", "0" }) {
			getAs(owner, "/api/groups/" + groupId + "/leaderboard?week=" + value)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400)); // a ProblemDetail, like every other error
		}
		// Checked before membership: a 400 says nothing about whether the group exists
		getAs(friend, "/api/groups/" + groupId + "/leaderboard?week=bogus").andExpect(status().isBadRequest());
	}

	@Test
	void leaderboardOutsiderGets404WithTheSameBodyAsDetailsForARandomId() throws Exception {
		String groupId = JsonPath.read(createGroup(owner, "Lakefront Crew"), "$.id");

		Map<String, Object> leaderboard = problemWithoutInstance(getAs(friend, "/api/groups/" + groupId + "/leaderboard"));
		Map<String, Object> details = problemWithoutInstance(getAs(friend, "/api/groups/" + UUID.randomUUID()));

		// LeaderboardService writes its own 404; it must stay identical to GroupService's
		assertEquals(404, leaderboard.get("status"));
		assertEquals(details, leaderboard);
	}
}
