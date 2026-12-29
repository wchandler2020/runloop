package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.runloop.group.GroupMember;
import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository;
import com.runloop.group.RunGroup;
import com.runloop.group.RunGroupRepository;
import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
}
