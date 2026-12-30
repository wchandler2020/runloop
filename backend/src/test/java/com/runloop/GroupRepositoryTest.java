package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.runloop.group.GroupMember;
import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository;
import com.runloop.group.GroupMemberRepository.LeaderboardRow;
import com.runloop.group.RunGroup;
import com.runloop.group.RunGroupRepository;
import com.runloop.run.Run;
import com.runloop.run.RunRepository;
import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * V4's tables and constraints against a real Postgres (Testcontainers): memberships,
 * the named constraints the code will translate, and ON DELETE CASCADE.
 * Lives in com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class GroupRepositoryTest {

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RunGroupRepository groupRepository;

	@Autowired
	private GroupMemberRepository memberRepository;

	@Autowired
	private RunRepository runRepository;

	// Leaderboard week: Mon 2026-06-01 00:00 to Mon 2026-06-08 00:00 in Chicago (CDT, UTC-5).
	// In the past on purpose: every membership is joined "now", so every counted run
	// started before its runner joined, and pre-join runs counting (5c decision) is tested too.
	private static final Instant WEEK_START = Instant.parse("2026-06-01T05:00:00Z");
	private static final Instant WEEK_END = Instant.parse("2026-06-08T05:00:00Z");
	private static final Instant MIDWEEK = Instant.parse("2026-06-03T12:00:00Z");

	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	private User owner;
	private User friend;

	@BeforeEach
	void freshUsers() {
		userRepository.deleteAll(); // ON DELETE CASCADE removes their groups and memberships too
		owner = userRepository.save(new User("owner@x.com", "not-a-real-hash", "Owner"));
		friend = userRepository.save(new User("friend@x.com", "not-a-real-hash", "Friend"));
	}

	/** A group plus its OWNER membership, the pair the service will always write together. */
	private RunGroup groupOwnedBy(User user, String name, String inviteCode) {
		RunGroup group = groupRepository.saveAndFlush(new RunGroup(name, inviteCode, user.getId()));
		memberRepository.saveAndFlush(new GroupMember(group.getId(), user.getId(), Role.OWNER));
		return group;
	}

	/**
	 * A 10-minute run starting at startedAt, due north near Central Park. 0.009 degrees of
	 * latitude is ~1 km, so km = 1 gives ~1000 m. Equal km give exactly equal distances.
	 */
	private void runFor(User user, Instant startedAt, double km) {
		LineString route = GPS.createLineString(new Coordinate[] {
				new Coordinate(-73.9665, 40.7812), new Coordinate(-73.9665, 40.7812 + 0.009 * km) });
		runRepository.save(new Run(user.getId(), startedAt, startedAt.plus(Duration.ofMinutes(10)), route));
	}

	private User member(RunGroup group, String email, String displayName) {
		User user = userRepository.save(new User(email, "not-a-real-hash", displayName));
		memberRepository.saveAndFlush(new GroupMember(group.getId(), user.getId(), Role.MEMBER));
		return user;
	}

	private List<LeaderboardRow> leaderboard(RunGroup group) {
		return memberRepository.findLeaderboard(group.getId(), WEEK_START, WEEK_END);
	}

	/** The name of the DB constraint a failed write violated, as the app will read it. */
	private static String violatedConstraint(DataIntegrityViolationException e) {
		assertTrue(e.getCause() instanceof ConstraintViolationException, "expected a constraint violation: " + e);
		return ((ConstraintViolationException) e.getCause()).getConstraintName();
	}

	@Test
	void savesGroupAndOwnerMembership() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");

		RunGroup reloaded = groupRepository.findByInviteCode("ABCD2345").orElseThrow();
		assertEquals(group.getId(), reloaded.getId());
		assertEquals("Lakefront Crew", reloaded.getName());
		assertEquals(owner.getId(), reloaded.getOwnerId());
		assertNotNull(reloaded.getCreatedAt()); // set by Postgres

		GroupMember membership = memberRepository.findByGroupIdAndUserId(group.getId(), owner.getId()).orElseThrow();
		assertEquals(Role.OWNER, membership.getRole()); // stored as 'OWNER', read back as the enum
		assertNotNull(membership.getJoinedAt());
		assertTrue(groupRepository.existsByInviteCode("ABCD2345"));
		assertFalse(groupRepository.existsByInviteCode("ZZZZ9999"));
	}

	@Test
	void duplicateMembershipViolatesGroupUserKey() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));

		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
				() -> memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER)));

		assertEquals("group_members_group_user_key", violatedConstraint(e));
	}

	@Test
	void duplicateInviteCodeViolatesInviteCodeKey() {
		groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");

		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
				() -> groupRepository.saveAndFlush(new RunGroup("Other", "ABCD2345", friend.getId())));

		assertEquals("run_groups_invite_code_key", violatedConstraint(e));
	}

	@Test
	void emptyOrTooLongNameViolatesNameLength() {
		for (String badName : List.of("", "   ", "x".repeat(61))) {
			DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
					() -> groupRepository.saveAndFlush(new RunGroup(badName, "NAME2345", owner.getId())),
					"name of length " + badName.length());
			assertEquals("run_groups_name_length", violatedConstraint(e));
		}
		groupRepository.saveAndFlush(new RunGroup("x".repeat(60), "NAME2345", owner.getId())); // 60 is allowed
	}

	@Test
	void deletingTheOwnerDeletesTheGroupAndEveryMembership() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));

		userRepository.delete(owner);

		assertFalse(groupRepository.existsById(group.getId()));
		assertTrue(memberRepository.findByGroupIdOrderByJoinedAt(group.getId()).isEmpty()); // friend's too
		assertTrue(userRepository.existsById(friend.getId())); // the friend's account stays
	}

	@Test
	void deletingAMemberRemovesOnlyTheirMembership() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));

		userRepository.delete(friend);

		assertTrue(groupRepository.existsById(group.getId()));
		List<GroupMember> members = memberRepository.findByGroupIdOrderByJoinedAt(group.getId());
		assertEquals(1, members.size());
		assertEquals(owner.getId(), members.get(0).getUserId());
	}

	@Test
	void myGroupsReturnsOnlyGroupsIAmIn() {
		RunGroup mine = groupOwnedBy(owner, "Morning Loop", "MINE2345");
		RunGroup joined = groupOwnedBy(friend, "Lakefront Crew", "JOIN2345");
		memberRepository.saveAndFlush(new GroupMember(joined.getId(), owner.getId(), Role.MEMBER));
		groupOwnedBy(friend, "Friends Only", "FRND2345"); // owner is not in this one

		List<RunGroup> groups = groupRepository.findGroupsOfUser(owner.getId());

		// By name: "Lakefront Crew" before "Morning Loop"
		assertEquals(List.of(joined.getId(), mine.getId()), groups.stream().map(RunGroup::getId).toList());
	}

	@Test
	void leaderboardRanksByDistanceWithSharedRanksAndZeroRunMembersLast() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));
		User third = member(group, "third@x.com", "Third");
		member(group, "zed@x.com", "Zed"); // no runs at all
		runFor(owner, MIDWEEK, 1);
		runFor(friend, MIDWEEK, 1); // same route: exactly the owner's distance, a tie
		runFor(third, MIDWEEK, 0.5);

		List<LeaderboardRow> rows = leaderboard(group);

		// Tie shares rank 1 and leaves a gap; within the tie by display name ("Friend" < "Owner")
		assertEquals(List.of(1L, 1L, 3L, 4L), rows.stream().map(LeaderboardRow::getRank).toList());
		assertEquals(List.of("Friend", "Owner", "Third", "Zed"),
				rows.stream().map(LeaderboardRow::getDisplayName).toList());
		assertEquals(List.of(1L, 1L, 1L, 0L), rows.stream().map(LeaderboardRow::getRunCount).toList());
		assertEquals(friend.getId(), rows.get(0).getUserId());
		assertEquals(rows.get(0).getTotalDistanceM(), rows.get(1).getTotalDistanceM());
		assertEquals(1000, rows.get(0).getTotalDistanceM(), 5);
		assertEquals(500, rows.get(2).getTotalDistanceM(), 5);
		assertEquals(0.0, rows.get(3).getTotalDistanceM()); // COALESCE: 0, not null
	}

	@Test
	void leaderboardWeekIsHalfOpen() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		runFor(owner, WEEK_START.minusMillis(1), 1); // last week
		runFor(owner, WEEK_START, 1); // counts: start is inclusive
		runFor(owner, WEEK_END, 1); // next week: end is exclusive

		LeaderboardRow row = leaderboard(group).get(0);

		assertEquals(1L, row.getRunCount());
		assertEquals(1000, row.getTotalDistanceM(), 5);
	}

	@Test
	void leaderboardHasOnlyThisGroupsMembersEachOnce() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));
		RunGroup other = groupOwnedBy(friend, "Friends Only", "FRND2345"); // friend is in two groups
		User outsider = member(other, "outsider@x.com", "Outsider"); // in the other group only
		runFor(friend, MIDWEEK, 1);
		runFor(outsider, MIDWEEK, 2);

		List<LeaderboardRow> rows = leaderboard(group);

		assertEquals(List.of(friend.getId(), owner.getId()), rows.stream().map(LeaderboardRow::getUserId).toList());
		assertEquals(1L, rows.get(0).getRunCount()); // not doubled by the second membership
	}

	@Test
	void leaderboardWithNoRunsThisWeekRanksEveryoneFirst() {
		RunGroup group = groupOwnedBy(owner, "Lakefront Crew", "ABCD2345");
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));
		runFor(owner, WEEK_END.plus(Duration.ofDays(1)), 1); // next week only

		List<LeaderboardRow> rows = leaderboard(group);

		// Everyone at 0 m ties: RANK() gives them all 1 (what a board looks like early on Monday)
		assertEquals(List.of(1L, 1L), rows.stream().map(LeaderboardRow::getRank).toList());
		assertEquals(List.of(0L, 0L), rows.stream().map(LeaderboardRow::getRunCount).toList());
	}
}
