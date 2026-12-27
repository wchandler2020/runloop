package com.runloop.user;

import java.time.Instant;
import java.util.UUID;

/**
 * What clients see of a user (register, /api/me). Deliberately has no password
 * hash field, so the hash can't be serialized by accident.
 */
public record UserResponse(UUID id, String email, String displayName, Instant createdAt) {

	public static UserResponse from(User user) {
		return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getCreatedAt());
	}
}
