package com.runloop.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.hibernate.annotations.Generated;

/**
 * One row of the users table (created by V2__create_users.sql).
 * Flyway owns the table; Hibernate only validates that this class matches it.
 */
@Entity
@Table(name = "users") // "user" is a reserved word in Postgres
public class User {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID) // Hibernate makes the UUID before insert
	private UUID id;

	@Column(nullable = false, unique = true)
	private String email;

	@Column(name = "password_hash", nullable = false)
	private String passwordHash;

	@Column(name = "display_name", nullable = false)
	private String displayName;

	// Set by Postgres (DEFAULT now()); Hibernate never writes it, only reads it back after insert.
	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	/** Required by JPA; not for application code. */
	protected User() {
	}

	public User(String email, String passwordHash, String displayName) {
		this.email = normalizeEmail(email);
		this.passwordHash = passwordHash;
		this.displayName = displayName;
	}

	/**
	 * Turns user-typed email into the stored form. The DB CHECK requires lowercase,
	 * so whatever this returns must equal its own lower(). UserRepository.findByEmail
	 * callers should pass their input through this too.
	 */
	public static String normalizeEmail(String email) {
		if (email == null || email.isBlank()) {
			throw new IllegalArgumentException("Email must not be blank");
		}
		return email.strip().toLowerCase(Locale.ROOT);
	}

	public UUID getId() {
		return id;
	}

	public String getEmail() {
		return email;
	}

	public String getPasswordHash() {
		return passwordHash;
	}

	public String getDisplayName() {
		return displayName;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
