package com.runloop.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.sql.SQLException;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

/**
 * Unit tests for AuthService's race handling. No Spring, no database:
 * the repository is a Mockito mock that throws on demand.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

	@Mock
	private UserRepository userRepository;

	@Mock
	private PasswordEncoder passwordEncoder;

	@InjectMocks
	private AuthService authService;

	@BeforeEach
	void emailLooksFreeThenSaveFails() {
		// The duplicate check passes, as if the other request hadn't committed yet
		when(userRepository.findByEmail("will@x.com")).thenReturn(Optional.empty());
		when(passwordEncoder.encode("password123")).thenReturn("hashed");
	}

	/** What Spring throws when Postgres rejects the INSERT because of a named constraint. */
	private static DataIntegrityViolationException violationOf(String constraintName) {
		return new DataIntegrityViolationException("insert failed",
				new ConstraintViolationException("constraint violated", new SQLException("constraint violated"),
						constraintName));
	}

	@Test
	void emailUniqueViolationBecomes409() {
		when(userRepository.saveAndFlush(any(User.class))).thenThrow(violationOf("users_email_key"));

		ResponseStatusException ex = assertThrows(ResponseStatusException.class,
				() -> authService.register("Will@x.com", "password123", "Will"));
		assertEquals(409, ex.getStatusCode().value());
	}

	@Test
	void otherConstraintViolationIsRethrown() {
		DataIntegrityViolationException original = violationOf("users_email_lowercase");
		when(userRepository.saveAndFlush(any(User.class))).thenThrow(original);

		DataIntegrityViolationException thrown = assertThrows(DataIntegrityViolationException.class,
				() -> authService.register("Will@x.com", "password123", "Will"));
		assertSame(original, thrown);
	}
}
