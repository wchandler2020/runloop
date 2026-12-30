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
import com.runloop.user.UserRepository;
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
}
