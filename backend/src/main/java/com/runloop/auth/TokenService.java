package com.runloop.auth;

import com.runloop.user.User;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues signed access tokens (JWTs) for users.
 * sub is the user's UUID, never the email: the email can change, the id can't.
 */
@Service
public class TokenService {

	public static final String ISSUER = "runloop";

	// Must be explicit: NimbusJwtEncoder's default header is RS256, which our HMAC key can't sign
	private static final JwsHeader HEADER = JwsHeader.with(MacAlgorithm.HS256).build();

	private final JwtEncoder jwtEncoder;
	private final Duration ttl;

	public TokenService(JwtEncoder jwtEncoder, @Value("${jwt.ttl}") Duration ttl) {
		this.jwtEncoder = jwtEncoder;
		this.ttl = ttl;
	}

	/** How long issued tokens are valid (jwt.ttl). The one place that owns the lifetime. */
	public Duration ttl() {
		return ttl;
	}

	/** Returns the compact token string ("header.payload.signature"). */
	public String issue(User user) {
		Instant now = Instant.now();

		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer(ISSUER)
				.subject(user.getId().toString())
				.issuedAt(now)
				.expiresAt(now.plus(ttl))
				.build();

		return jwtEncoder.encode(JwtEncoderParameters.from(HEADER, claims)).getTokenValue();
	}
}
