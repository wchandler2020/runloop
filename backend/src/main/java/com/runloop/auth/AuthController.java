package com.runloop.auth;

import com.runloop.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP side of authentication: JSON in, JSON out, status codes, validation.
 * Business rules live in AuthService.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthService authService;

	public AuthController(AuthService authService) {
		this.authService = authService;
	}

	/** Body of POST /api/auth/register. Checked by @Valid before register() runs. */
	public record RegisterRequest(
			@NotBlank @Email String email,
			// max 72: BCrypt ignores input past 72 bytes (AuthService also checks bytes)
			@NotBlank @Size(min = 8, max = 72) String password,
			@NotBlank @Size(max = 50) String displayName) {
	}

	/** What clients see of a user. Deliberately has no password hash field. */
	public record UserResponse(UUID id, String email, String displayName, Instant createdAt) {

		static UserResponse from(User user) {
			return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getCreatedAt());
		}
	}

	/** Body of POST /api/auth/login. No @Email/@Size: a bad value just fails as invalid credentials. */
	public record LoginRequest(@NotBlank String email, @NotBlank String password) {
	}

	/** OAuth2-style token response; expiresIn is in seconds. */
	public record LoginResponse(String accessToken, String tokenType, long expiresIn) {
	}

	// 201 without a Location header: there is no GET /api/users/{id} to point to yet
	@PostMapping("/register")
	@ResponseStatus(HttpStatus.CREATED)
	public UserResponse register(@Valid @RequestBody RegisterRequest request) {
		User user = authService.register(request.email(), request.password(), request.displayName());
		return UserResponse.from(user);
	}

	@PostMapping("/login")
	public LoginResponse login(@Valid @RequestBody LoginRequest request) {
		AuthService.LoginResult result = authService.login(request.email(), request.password());
		return new LoginResponse(result.accessToken(), "Bearer", result.expiresInSeconds());
	}
}
