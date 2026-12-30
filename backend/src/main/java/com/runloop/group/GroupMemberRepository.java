package com.runloop.group;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for GroupMember. Spring generates the implementation at startup. */
public interface GroupMemberRepository extends JpaRepository<GroupMember, UUID> {

	/** Members of a group, earliest first; served by group_members_group_user_key's index. */
	List<GroupMember> findByGroupIdOrderByJoinedAt(UUID groupId);

	/** One user's membership in a group (their role), if any. */
	Optional<GroupMember> findByGroupIdAndUserId(UUID groupId, UUID userId);

	/** The access check for group endpoints: is this user in this group? */
	boolean existsByGroupIdAndUserId(UUID groupId, UUID userId);

	/**
	 * Members of a group with their display names, earliest first. One query: GroupMember has
	 * no @ManyToOne, so users are joined by id. Emails are never selected: members
	 * see each other's display names only.
	 */
	@Query("""
			select m.userId as userId, u.displayName as displayName, m.role as role, m.joinedAt as joinedAt
			from GroupMember m, User u
			where u.id = m.userId and m.groupId = :groupId
			order by m.joinedAt, m.userId""")
	List<MemberView> findMemberViews(@Param("groupId") UUID groupId);

	/** Closed projection: only these columns are read, like RunRepository.RunSummary. */
	interface MemberView {

		UUID getUserId();

		String getDisplayName();

		GroupMember.Role getRole();

		Instant getJoinedAt();

	}

}
