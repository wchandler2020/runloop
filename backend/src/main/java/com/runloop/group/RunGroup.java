package com.runloop.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Generated;

/**
 * One run group (table run_groups, created by V4__create_groups.sql).
 * Flyway owns the table; Hibernate only validates that this class matches it.
 */
@Entity
@Table(name = "run_groups") // "groups" is close to the reserved word GROUP; a clear prefix avoids quoting
public class RunGroup {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID) // Hibernate makes the UUID before insert
	private UUID id;

	@Column(nullable = false)
	private String name;

	@Column(name = "invite_code", nullable = false, unique = true)
	private String inviteCode;

	// Plain id, no @ManyToOne (like Run.userId): the foreign key guarantees the user exists.
	// updatable = false: a group's owner never changes through this entity.
	@Column(name = "owner_id", nullable = false, updatable = false)
	private UUID ownerId;

	// Set by Postgres (DEFAULT now()); Hibernate never writes it, only reads it back after insert.
	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	/** Required by JPA; not for application code. */
	protected RunGroup() {
	}

	public RunGroup(String name, String inviteCode, UUID ownerId) {
		this.name = name;
		this.inviteCode = inviteCode;
		this.ownerId = ownerId;
	}

	public UUID getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public String getInviteCode() {
		return inviteCode;
	}

	public UUID getOwnerId() {
		return ownerId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
