package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.runloop.group.GroupMember;
import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository;
import com.runloop.group.GroupMemberRepository.MemberView;
import com.runloop.group.GroupService;
import com.runloop.group.GroupService.GroupDetails;
import com.runloop.group.RunGroup;
import com.runloop.group.RunGroupRepository;
import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * GroupService against a real Postgres (Testcontainers).
 *
 * Deliberately NOT @Transactional (and not @DataJpaTest, which is transactional by default):
 * inside a test-managed transaction, TransactionTemplate would join it instead of starting
 * one per attempt, and the retry test would prove nothing. Rows are cleaned explicitly.
 * Lives in com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class GroupServiceTest {

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RunGroupRepository groupRepository;

	@Autowired
	private GroupMemberRepository memberRepository;

	@Autowired
	private TransactionTemplate transactionTemplate;

	private User owner;
	private User friend;

	@BeforeEach
	void cleanAndCreateUsers() {
		userRepository.deleteAll(); // ON DELETE CASCADE removes every group and membership too
		owner = userRepository.save(new User("owner@x.com", "not-a-real-hash", "Owner"));
		friend = userRepository.save(new User("friend@x.com", "not-a-real-hash", "Friend"));
	}

	/** A GroupService whose invite codes come from this list, in order (then forever the last one). */
	private GroupService serviceWithCodes(String... codes) {
		Iterator<String> next = Stream.iterate(0, i -> i + 1)
			.map(i -> codes[Math.min(i, codes.length - 1)])
			.iterator();
		return new GroupService(groupRepository, memberRepository, transactionTemplate, next::next);
	}

	private long ownerRows(UUID groupId) {
		return memberRepository.findByGroupIdOrderByJoinedAt(groupId).stream()
			.filter(m -> m.getRole() == Role.OWNER)
			.count();
	}

	private static void assertStatus(int status, String reason, ResponseStatusException e) {
		assertEquals(status, e.getStatusCode().value());
		assertEquals(reason, e.getReason());
	}

	// ---- create ----

	@Test
	void createWritesTheGroupAndExactlyOneOwnerRow() {
		RunGroup group = serviceWithCodes("ABCD2345").create(owner.getId(), "  Lakefront Crew  ");

		assertEquals("Lakefront Crew", group.getName()); // stripped
		assertEquals("ABCD2345", group.getInviteCode());
		assertEquals(owner.getId(), group.getOwnerId());
		assertEquals(1, ownerRows(group.getId()));
		assertEquals(1, memberRepository.count());
	}

	@Test
	void takenCodeIsRetriedAndTheFailedAttemptLeavesNothingBehind() {
		serviceWithCodes("TAKEN234").create(friend.getId(), "First");

		RunGroup group = serviceWithCodes("TAKEN234", "FRESH234").create(owner.getId(), "Second");

		assertEquals("FRESH234", group.getInviteCode());
		assertEquals(2, groupRepository.count());   // "First" and "Second", nothing half-made
		assertEquals(2, memberRepository.count());  // one OWNER row each
		assertEquals(1, ownerRows(group.getId()));
	}

	@Test
	void givesUpAfterMaxAttempts() {
		serviceWithCodes("TAKEN234").create(friend.getId(), "First");

		assertThrows(IllegalStateException.class,
				() -> serviceWithCodes("TAKEN234").create(owner.getId(), "Never"));

		assertEquals(1, groupRepository.count());
		assertEquals(1, memberRepository.count());
	}

	@Test
	void blankOrTooLongNameIs400() {
		for (String badName : List.of("   ", "x".repeat(61))) {
			ResponseStatusException e = assertThrows(ResponseStatusException.class,
					() -> serviceWithCodes("NAME2345").create(owner.getId(), badName),
					"name of length " + badName.length());
			assertEquals(400, e.getStatusCode().value());
		}
		assertEquals(0, groupRepository.count());
	}

	// ---- join ----

	@Test
	void joinUnknownCodeIs404() {
		ResponseStatusException e = assertThrows(ResponseStatusException.class,
				() -> serviceWithCodes("UNUSED23").join(friend.getId(), "NOPE2345"));

		assertStatus(404, "No group with this code", e);
	}

	@Test
	void joinMatchesCodeIgnoringCaseAndSpaces() {
		GroupService service = serviceWithCodes("JNWX2345");
		RunGroup group = service.create(owner.getId(), "Lakefront Crew");

		RunGroup joined = service.join(friend.getId(), "  jnwx2345 ");

		assertEquals(group.getId(), joined.getId());
		GroupMember membership = memberRepository.findByGroupIdAndUserId(group.getId(), friend.getId()).orElseThrow();
		assertEquals(Role.MEMBER, membership.getRole());
	}

	@Test
	void joinTwiceIs409() {
		GroupService service = serviceWithCodes("JNWX2345");
		service.create(owner.getId(), "Lakefront Crew");
		service.join(friend.getId(), "JNWX2345");

		ResponseStatusException e = assertThrows(ResponseStatusException.class,
				() -> service.join(friend.getId(), "JNWX2345"));

		assertStatus(409, "Already a member", e);
	}

	// ---- details ----

	@Test
	void detailsListsMembersWithDisplayNamesInJoinOrder() {
		GroupService service = serviceWithCodes("JNWX2345");
		RunGroup group = service.create(owner.getId(), "Lakefront Crew");
		service.join(friend.getId(), "JNWX2345");

		GroupDetails details = service.details(group.getId(), friend.getId());

		assertEquals(group.getId(), details.group().getId());
		List<MemberView> members = details.members();
		assertEquals(List.of("Owner", "Friend"), members.stream().map(MemberView::getDisplayName).toList());
		assertEquals(List.of(Role.OWNER, Role.MEMBER), members.stream().map(MemberView::getRole).toList());
	}

	@Test
	void detailsForAnOutsiderIs404LikeARandomId() {
		RunGroup group = serviceWithCodes("ABCD2345").create(owner.getId(), "Lakefront Crew");
		GroupService service = serviceWithCodes("UNUSED23");

		ResponseStatusException outsider = assertThrows(ResponseStatusException.class,
				() -> service.details(group.getId(), friend.getId()));
		ResponseStatusException random = assertThrows(ResponseStatusException.class,
				() -> service.details(UUID.randomUUID(), friend.getId()));

		assertStatus(404, "Group not found", outsider);
		assertStatus(404, "Group not found", random); // nothing tells "exists, not yours" from "doesn't exist"
	}
}
