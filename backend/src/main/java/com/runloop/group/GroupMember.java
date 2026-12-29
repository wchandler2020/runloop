package com.runloop.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Generated;

/**
 * One user's membership in one run group (table group_members, V4__create_groups.sql).
 * UNIQUE (group_id, user_id) in the DB: a user is in a group at most once.
 */
@Entity
@Table(name = "group_members")
public class GroupMember {

	/** Stored as text ('OWNER', 'MEMBER'); the DB CHECK group_members_role_valid allows only these. */
	public enum Role {
		OWNER,
		MEMBER
	}

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	// Plain ids, no @ManyToOne (like Run.userId): the foreign keys guarantee both exist,
	// and listing members never fires one extra query per row (N+1).
	@Column(name = "group_id", nullable = false, updatable = false)
	private UUID groupId;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	// STRING, never ORDINAL: storing 0/1 would silently change meaning if the enum were reordered
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Role role;

	// Set by Postgres (DEFAULT now()); Hibernate never writes it, only reads it back after insert.
	@Generated
	@Column(name = "joined_at", nullable = false, insertable = false, updatable = false)
	private Instant joinedAt;

	/** Required by JPA; not for application code. */
	protected GroupMember() {
	}

	public GroupMember(UUID groupId, UUID userId, Role role) {
		this.groupId = groupId;
		this.userId = userId;
		this.role = role;
	}

	public UUID getId() {
		return id;
	}

	public UUID getGroupId() {
		return groupId;
	}

	public UUID getUserId() {
		return userId;
	}

	public Role getRole() {
		return role;
	}

	public Instant getJoinedAt() {
		return joinedAt;
	}

}
