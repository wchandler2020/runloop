package com.runloop.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.sql.SQLException;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

/**
 * Unit tests for AuthService cases that are hard to cause for real: the register
 * race and login timing. No Spring, no database: dependencies are Mockito mocks.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

	@Mock
	private UserRepository userRepository;

	@Mock
	private PasswordEncoder passwordEncoder;

	@Mock
	private TokenService tokenService;

	@InjectMocks
	private AuthService authService;

	/** The duplicate check passes, as if the other request hadn't committed yet. */
	private void emailLooksFree() {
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
		emailLooksFree();
		when(userRepository.saveAndFlush(any(User.class))).thenThrow(violationOf("users_email_key"));

		ResponseStatusException ex = assertThrows(ResponseStatusException.class,
				() -> authService.register("Will@x.com", "password123", "Will"));
		assertEquals(409, ex.getStatusCode().value());
	}

	@Test
	void otherConstraintViolationIsRethrown() {
		emailLooksFree();
		DataIntegrityViolationException original = violationOf("users_email_lowercase");
		when(userRepository.saveAndFlush(any(User.class))).thenThrow(original);

		DataIntegrityViolationException thrown = assertThrows(DataIntegrityViolationException.class,
				() -> authService.register("Will@x.com", "password123", "Will"));
		assertSame(original, thrown);
	}

	@Test
	void unknownEmailStillRunsBcryptAgainstDummyHash() {
		// Built by hand (not @InjectMocks) so encode() is stubbed before the constructor makes the dummy hash
		when(passwordEncoder.encode(anyString())).thenReturn("dummy-hash");
		AuthService service = new AuthService(userRepository, passwordEncoder, tokenService);
		when(userRepository.findByEmail("nobody@x.com")).thenReturn(Optional.empty());

		ResponseStatusException ex = assertThrows(ResponseStatusException.class,
				() -> service.login("nobody@x.com", "password123"));

		assertEquals(401, ex.getStatusCode().value());
		verify(passwordEncoder).matches("password123", "dummy-hash"); // the timing protection ran
		verifyNoInteractions(tokenService); // and no token was issued
	}
}
