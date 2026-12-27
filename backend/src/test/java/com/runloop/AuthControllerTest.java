package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.runloop.user.UserRepository;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Full-stack tests for POST /api/auth/register and /login: HTTP, security,
 * validation, AuthService and a real PostGIS (Testcontainers). Lives in
 * com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JwtDecoder jwtDecoder;

	@BeforeEach
	void cleanUsers() {
		userRepository.deleteAll();
	}

	private ResultActions register(String email, String password, String displayName) throws Exception {
		String json = """
				{"email":"%s","password":"%s","displayName":"%s"}""".formatted(email, password, displayName);
		return mockMvc.perform(post("/api/auth/register")
				.contentType(MediaType.APPLICATION_JSON)
				.content(json));
	}

	private ResultActions login(String email, String password) throws Exception {
		String json = """
				{"email":"%s","password":"%s"}""".formatted(email, password);
		return mockMvc.perform(post("/api/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content(json));
	}

	@Test
	void validRegisterReturns201WithoutHash() throws Exception {
		register("will@x.com", "password123", "Will")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").exists())
			.andExpect(jsonPath("$.email").value("will@x.com"))
			.andExpect(jsonPath("$.displayName").value("Will"))
			.andExpect(jsonPath("$.createdAt").exists())
			.andExpect(jsonPath("$.passwordHash").doesNotExist())
			.andExpect(jsonPath("$.password").doesNotExist());
	}

	@Test
	void sameEmailDifferentCaseReturns409() throws Exception {
		register("will@x.com", "password123", "Will").andExpect(status().isCreated());

		register("WILL@x.com", "password123", "Will")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Email already registered"));
	}

	@Test
	void invalidEmailReturns400WithEmailError() throws Exception {
		register("not-an-email", "password123", "Will")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.email").exists());
	}

	@Test
	void shortPasswordReturns400WithPasswordError() throws Exception {
		register("will@x.com", "1234567", "Will")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.password").exists());
	}

	@Test
	void passwordOver72BytesReturns400FromByteGuard() throws Exception {
		// 19 x U+1F600: 38 UTF-16 chars (passes @Size max 72) but 76 UTF-8 bytes
		String emojiPassword = "😀".repeat(19);

		register("will@x.com", emojiPassword, "Will")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("Password is too long"))
			.andExpect(jsonPath("$.errors").doesNotExist()); // proves @Valid didn't reject it
	}

	@Test
	void storedHashMatchesPassword() throws Exception {
		register("will@x.com", "password123", "Will").andExpect(status().isCreated());

		String hash = userRepository.findByEmail("will@x.com").orElseThrow().getPasswordHash();
		assertTrue(passwordEncoder.matches("password123", hash));
	}

	@Test
	void loginReturnsTokenWhoseSubIsTheUserId() throws Exception {
		register("will@x.com", "password123", "Will").andExpect(status().isCreated());
		UUID userId = userRepository.findByEmail("will@x.com").orElseThrow().getId();

		String body = login("will@x.com", "password123")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tokenType").value("Bearer"))
			.andExpect(jsonPath("$.expiresIn").value(604800)) // 7 days in seconds
			.andReturn().getResponse().getContentAsString();

		String token = JsonPath.read(body, "$.accessToken");
		assertEquals(userId.toString(), jwtDecoder.decode(token).getSubject());
	}

	@Test
	void loginWithUppercaseEmailSucceeds() throws Exception {
		register("will@x.com", "password123", "Will").andExpect(status().isCreated());

		login("WILL@X.COM", "password123").andExpect(status().isOk());
	}

	@Test
	void loginWithWrongPasswordReturns401() throws Exception {
		register("will@x.com", "password123", "Will").andExpect(status().isCreated());

		login("will@x.com", "wrong-password")
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.detail").value("Invalid email or password"));
	}

	@Test
	void unknownEmailGetsExactlyTheSameResponseAsWrongPassword() throws Exception {
		register("will@x.com", "password123", "Will").andExpect(status().isCreated());

		String wrongPassword = login("will@x.com", "wrong-password")
			.andExpect(status().isUnauthorized())
			.andReturn().getResponse().getContentAsString();
		String unknownEmail = login("nobody@x.com", "password123")
			.andExpect(status().isUnauthorized())
			.andReturn().getResponse().getContentAsString();

		// Byte-for-byte equal: nothing in the body reveals whether the email exists
		assertEquals(wrongPassword, unknownEmail);
	}
}
