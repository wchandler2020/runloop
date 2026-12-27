package com.runloop;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.runloop.auth.TokenService;
import com.runloop.config.JwtConfig;
import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Bearer-token checks on a protected endpoint (GET /api/me), using real tokens
 * from /api/auth/login or hand-made bad ones. Lives in com.runloop because
 * TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class MeEndpointTest {

	// The resource server's 401 for a token that failed verification
	private static final String INVALID_TOKEN = "error=\"invalid_token\"";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private JwtEncoder jwtEncoder; // the app's real encoder, signing with the test secret

	@BeforeEach
	void cleanUsers() {
		userRepository.deleteAll();
	}

	/** Registers a user, logs in through the real endpoint, and returns the access token. */
	private String registerAndLogin(String email) throws Exception {
		String credentials = """
				{"email":"%s","password":"password123","displayName":"Someone"}""".formatted(email);
		mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(credentials))
			.andExpect(status().isCreated());
		String body = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	private ResultActions getMe(String token) throws Exception {
		return mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	private User user(String email) {
		return userRepository.findByEmail(email).orElseThrow();
	}

	@Test
	void noTokenReturns401WithBearerChallenge() throws Exception {
		// Spring Security 7 also appends resource_metadata="..." (RFC 9728), so only the scheme is checked
		mockMvc.perform(get("/api/me"))
			.andExpect(status().isUnauthorized())
			.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
	}

	@Test
	void validTokenReturnsOwnProfile() throws Exception {
		String token = registerAndLogin("will@x.com");

		getMe(token)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.email").value("will@x.com"))
			.andExpect(jsonPath("$.id").value(user("will@x.com").getId().toString()))
			.andExpect(jsonPath("$.passwordHash").doesNotExist());
	}

	@Test
	void tamperedPayloadReturns401() throws Exception {
		String token = registerAndLogin("will@x.com");
		registerAndLogin("victim@x.com");
		String willId = user("will@x.com").getId().toString();
		String victimId = user("victim@x.com").getId().toString();

		// Rewrite the payload to claim to be another REAL user, keeping Will's signature.
		// (A real victim matters: a random UUID could also fail as "user no longer exists".)
		String[] parts = token.split("\\.");
		String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		String forgedPayload = Base64.getUrlEncoder().withoutPadding()
			.encodeToString(payload.replace(willId, victimId).getBytes(StandardCharsets.UTF_8));
		String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

		getMe(tampered)
			.andExpect(status().isUnauthorized())
			.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString(INVALID_TOKEN)));
	}

	@Test
	void tokenSignedWithAnotherSecretReturns401() throws Exception {
		registerAndLogin("will@x.com");
		JwtEncoder otherEncoder = new JwtConfig()
			.jwtEncoder(JwtConfig.hmacKey("a-completely-different-32-byte-secret!!!"));
		String forged = new TokenService(otherEncoder, Duration.ofDays(7)).issue(user("will@x.com"));

		getMe(forged)
			.andExpect(status().isUnauthorized())
			.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString(INVALID_TOKEN)));
	}

	@Test
	void expiredTokenReturns401() throws Exception {
		registerAndLogin("will@x.com");
		// Built by hand with the app's real key: TokenService can't make one, because
		// JwtClaimsSet refuses exp before iat. exp is 5 min ago, beyond the 60 s clock skew.
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.issuer(TokenService.ISSUER)
			.subject(user("will@x.com").getId().toString())
			.issuedAt(now.minus(Duration.ofMinutes(10)))
			.expiresAt(now.minus(Duration.ofMinutes(5)))
			.build();
		String expired = jwtEncoder
			.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
			.getTokenValue();

		getMe(expired)
			.andExpect(status().isUnauthorized())
			.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString(INVALID_TOKEN)));
	}

	@Test
	void validTokenForDeletedUserReturns401() throws Exception {
		String token = registerAndLogin("will@x.com");
		userRepository.deleteAll();

		// The token itself is fine, so this 401 comes from UserController, as a ProblemDetail
		getMe(token)
			.andExpect(status().isUnauthorized())
			.andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
			.andExpect(jsonPath("$.detail").value("User no longer exists"));
	}
}
