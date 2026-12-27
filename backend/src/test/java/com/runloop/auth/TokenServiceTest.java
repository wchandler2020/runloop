package com.runloop.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.runloop.config.JwtConfig;
import com.runloop.user.User;
import java.time.Duration;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Unit tests for TokenService and the JwtConfig beans, without a Spring context.
 * The secrets here are test-only values.
 */
class TokenServiceTest {

	private static final String SECRET = "unit-test-secret-at-least-32-bytes-long!!";
	private static final String OTHER_SECRET = "a-completely-different-32-byte-secret!!!";

	private final JwtConfig jwtConfig = new JwtConfig();
	private final UUID userId = UUID.randomUUID();

	private TokenService tokenService;
	private User user;

	@BeforeEach
	void setUp() {
		SecretKey key = JwtConfig.hmacKey(SECRET);
		tokenService = new TokenService(jwtConfig.jwtEncoder(key), Duration.ofDays(7));

		// User's id is set by Hibernate on save, so a mock supplies it here
		user = mock(User.class);
		when(user.getId()).thenReturn(userId);
	}

	@Test
	void issuedTokenDecodesWithExpectedClaims() {
		String token = tokenService.issue(user);

		Jwt jwt = jwtConfig.jwtDecoder(JwtConfig.hmacKey(SECRET)).decode(token);
		assertEquals(userId.toString(), jwt.getSubject());
		assertEquals(TokenService.ISSUER, jwt.getClaimAsString("iss"));
		assertEquals(Duration.ofDays(7), Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()));
	}

	@Test
	void tokenSignedWithAnotherSecretIsRejected() {
		String token = tokenService.issue(user);

		JwtDecoder otherDecoder = jwtConfig.jwtDecoder(JwtConfig.hmacKey(OTHER_SECRET));
		assertThrows(JwtException.class, () -> otherDecoder.decode(token));
	}

	@Test
	void secretShorterThan32BytesFailsFast() {
		assertThrows(IllegalStateException.class, () -> JwtConfig.hmacKey("too-short"));
	}
}
