package com.runloop.group;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Database access for GroupMember. Spring generates the implementation at startup. */
public interface GroupMemberRepository extends JpaRepository<GroupMember, UUID> {

	/** Members of a group, earliest first; served by group_members_group_user_key's index. */
	List<GroupMember> findByGroupIdOrderByJoinedAt(UUID groupId);

	/** One user's membership in a group (their role), if any. */
	Optional<GroupMember> findByGroupIdAndUserId(UUID groupId, UUID userId);

	/** The access check for group endpoints: is this user in this group? */
	boolean existsByGroupIdAndUserId(UUID groupId, UUID userId);

}
