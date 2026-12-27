package com.runloop.user;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;


/**
 * Endpoints about the signed-in user. Only reachable with a valid bearer token
 * (SecurityConfig), so the Jwt principal is always present here.
 * A plain read with no business rules, so it uses the repository directly.
 */
@RestController
@RequestMapping("/api")
public class UserController {

	private final UserRepository userRepository;

	public UserController(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	/** The caller's own profile; who "me" is comes from the token's sub (the user's UUID). */
	@GetMapping("/me")
	public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
		// Safe: only tokens we signed get here, and TokenService always puts a UUID in sub
		UUID userId = UUID.fromString(jwt.getSubject());

		User user = userRepository.findById(userId)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User no longer exists"));
		return UserResponse.from(user);
	}
}
