package com.runloop.auth;

import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.hibernate.exception.ConstraintViolationException;

/**
 * Account rules: normalize email, reject duplicates, hash the password, save.
 * Knows nothing about JSON; AuthController handles HTTP.
 */
@Service
public class AuthService {

	// BCrypt only uses the first 72 bytes, and Spring Security throws past that
	private static final int BCRYPT_MAX_BYTES = 72;

	private final UserRepository userRepository;
	private final PasswordEncoder passwordEncoder;

	public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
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
