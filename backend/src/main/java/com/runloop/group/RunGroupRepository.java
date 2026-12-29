package com.runloop.group;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for RunGroup. Spring generates the implementation at startup. */
public interface RunGroupRepository extends JpaRepository<RunGroup, UUID> {

	/** Joining by code; the code is unique (run_groups_invite_code_key). */
	Optional<RunGroup> findByInviteCode(String inviteCode);

	/** For generating a fresh code: try again if this one is taken. */
	boolean existsByInviteCode(String inviteCode);

	/**
	 * "My groups": every group the user is a member of (as OWNER or MEMBER), by name.
	 * One query; the subquery uses group_members_user_idx.
	 */
	@Query("""
			select g from RunGroup g
			where g.id in (select m.groupId from GroupMember m where m.userId = :userId)
			order by g.name, g.id""")
	List<RunGroup> findGroupsOfUser(@Param("userId") UUID userId);

}
