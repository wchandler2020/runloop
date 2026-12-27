package com.runloop.auth;

import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.hibernate.exception.ConstraintViolationException;

/**
 * Account rules: register (normalize email, reject duplicates, hash, save) and
 * login (check credentials, issue a token). Knows nothing about JSON; AuthController handles HTTP.
 */
@Service
public class AuthService {

	// BCrypt only uses the first 72 bytes, and Spring Security throws past that
	private static final int BCRYPT_MAX_BYTES = 72;

	// Same answer for unknown email and wrong password, so login can't reveal which emails exist
	private static final String INVALID_CREDENTIALS = "Invalid email or password";

	/** What a successful login produces; AuthController turns it into JSON. */
	public record LoginResult(String accessToken, long expiresInSeconds) {
	}

	private final UserRepository userRepository;
	private final PasswordEncoder passwordEncoder;
	private final TokenService tokenService;

	// A real BCrypt hash of a random password, made with the same encoder (same cost) as real
	// hashes. Login checks unknown emails against it so they take as long as known ones.
	private final String dummyHash;

	public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, TokenService tokenService) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
		this.tokenService = tokenService;
		this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
	}

	/**
	 * Checks email and password and issues a token. Any failure is the same 401,
	 * whether the email is unknown or the password is wrong.
	 */
	public LoginResult login(String email, String password) {
		String normalizedEmail = User.normalizeEmail(email);

		// Registration never accepts more than 72 bytes, so no account can have this password.
		// Checking first also avoids BCrypt's IllegalArgumentException (a 500).
		if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
			throw invalidCredentials();
		}

		Optional<User> user = userRepository.findByEmail(normalizedEmail);
		// Unknown email: still run BCrypt (against the dummy hash) so both paths take about the same time
		String hash = user.map(User::getPasswordHash).orElse(dummyHash);
		boolean passwordMatches = passwordEncoder.matches(password, hash);

		if (user.isEmpty() || !passwordMatches) {
			throw invalidCredentials();
		}
		return new LoginResult(tokenService.issue(user.get()), tokenService.ttl().toSeconds());
	}

	private static ResponseStatusException invalidCredentials() {
		return new ResponseStatusException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
	}

	/**
	 * Creates a user. Deliberately not @Transactional: saveAndFlush must send the
	 * INSERT inside the try below, not later at commit, so a unique-constraint
	 * violation can be caught here.
	 */
	public User register(String email, String password, String displayName) {
		String normalizedEmail = User.normalizeEmail(email);

		// @Size counts characters; multi-byte characters (é, emoji) can exceed 72 bytes
		if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is too long");
		}

		if (userRepository.findByEmail(normalizedEmail).isPresent()) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
		}

		User user = new User(normalizedEmail, passwordEncoder.encode(password), displayName.strip());
		try {
			// Flushing also reads back created_at, which Postgres sets
			return userRepository.saveAndFlush(user);
		} catch (DataIntegrityViolationException e) {
			// Another request inserted the same email between the check above and this save.
			if(e.getCause() instanceof ConstraintViolationException cve && "users_email_key".equals(cve.getConstraintName())){
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered", e);
			}else {
				throw e;
			}

		}
	}
}
