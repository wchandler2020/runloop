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

	/**
	 * A group's leaderboard for one week: every member, with their total distance and run
	 * count for runs that started in [start, end), ranked by distance. One query, aggregated
	 * by Postgres. Native SQL for RANK() and because runs are joined by id, not by mapping.
	 *
	 * - LEFT JOIN, with the time window in its ON clause: members with no runs that week stay,
	 *   at 0 m and 0 runs. In WHERE, the window would drop them (r.started_at is NULL there).
	 * - COUNT(r.id), not COUNT(*): a member with no runs still has one joined row, all NULLs.
	 * - RANK(): ties share a rank and leave a gap (1, 1, 3). Within a rank, by display name,
	 *   then user id, so the order never depends on the plan Postgres picks.
	 * - Runs from before the member joined count (5c decision): joined_at is not checked.
	 * - Display names only, never emails. Each member's runs come from runs_user_started_idx.
	 *
	 * Aliases are quoted so Postgres keeps their case and they match the getters below.
	 */
	@Query(nativeQuery = true, value = """
			SELECT RANK() OVER (ORDER BY COALESCE(SUM(r.distance_m), 0) DESC) AS "rank",
			       m.user_id                     AS "userId",
			       u.display_name                AS "displayName",
			       COALESCE(SUM(r.distance_m), 0) AS "totalDistanceM",
			       COUNT(r.id)                   AS "runCount"
			FROM group_members m
			JOIN users u ON u.id = m.user_id
			LEFT JOIN runs r ON r.user_id = m.user_id
			                AND r.started_at >= :start
			                AND r.started_at < :end
			WHERE m.group_id = :groupId
			GROUP BY m.user_id, u.display_name
			ORDER BY "rank", u.display_name, m.user_id""")
	List<LeaderboardRow> findLeaderboard(@Param("groupId") UUID groupId, @Param("start") Instant start,
			@Param("end") Instant end);

	/** One leaderboard row, read from the native query's aliases. */
	interface LeaderboardRow {

		Long getRank();

		UUID getUserId();

		String getDisplayName();

		Double getTotalDistanceM();

		Long getRunCount();

	}

	/** Closed projection: only these columns are read, like RunRepository.RunSummary. */
	interface MemberView {

		UUID getUserId();

		String getDisplayName();

		GroupMember.Role getRole();

		Instant getJoinedAt();

	}

}
