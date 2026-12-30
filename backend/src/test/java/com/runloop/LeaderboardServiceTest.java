package com.runloop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.runloop.group.GroupMember;
import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository;
import com.runloop.group.GroupMemberRepository.LeaderboardRow;
import com.runloop.group.LeaderboardService;
import com.runloop.group.LeaderboardService.Leaderboard;
import com.runloop.group.LeaderboardWeek.Range;
import com.runloop.group.LeaderboardWeek.Which;
import com.runloop.group.RunGroup;
import com.runloop.group.RunGroupRepository;
import com.runloop.run.Run;
import com.runloop.run.RunRepository;
import com.runloop.user.User;
import com.runloop.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.server.ResponseStatusException;

/**
 * LeaderboardService against a real Postgres (Testcontainers), with a frozen clock:
 * the membership check, and CURRENT vs PREVIOUS picking different runs. The ranking itself
 * is tested in GroupRepositoryTest; the week arithmetic in LeaderboardWeekTest.
 * Lives in com.runloop because TestcontainersConfiguration is package-private.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class LeaderboardServiceTest {

	private static final ZoneId CHICAGO = ZoneId.of("America/Chicago");

	// "Now" is Wed 2026-06-10 07:00 in Chicago (CDT, UTC-5)
	private static final Clock NOW = Clock.fixed(Instant.parse("2026-06-10T12:00:00Z"), ZoneOffset.UTC);

	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RunGroupRepository groupRepository;

	@Autowired
	private GroupMemberRepository memberRepository;

	@Autowired
	private RunRepository runRepository;

	/** The Spring bean: real Clock, zone from leaderboard.time-zone. */
	@Autowired
	private LeaderboardService springService;

	private LeaderboardService service;
	private User owner;
	private User friend;
	private RunGroup group;

	@BeforeEach
	void cleanAndCreateGroup() {
		userRepository.deleteAll(); // ON DELETE CASCADE removes groups, memberships and runs too
		service = new LeaderboardService(memberRepository, NOW, CHICAGO);
		owner = userRepository.save(new User("owner@x.com", "not-a-real-hash", "Owner"));
		friend = userRepository.save(new User("friend@x.com", "not-a-real-hash", "Friend"));
		group = groupRepository.saveAndFlush(new RunGroup("Lakefront Crew", "ABCD2345", owner.getId()));
		memberRepository.saveAndFlush(new GroupMember(group.getId(), owner.getId(), Role.OWNER));
	}

	/** A 10-minute run due north near Central Park; 0.009 degrees of latitude is ~1 km. */
	private void runFor(User user, String startedAt, double km) {
		Instant start = Instant.parse(startedAt);
		runRepository.save(new Run(user.getId(), start, start.plus(Duration.ofMinutes(10)),
				GPS.createLineString(new Coordinate[] {
						new Coordinate(-73.9665, 40.7812), new Coordinate(-73.9665, 40.7812 + 0.009 * km) })));
	}

	private static List<UUID> userIds(Leaderboard board) {
		return board.rows().stream().map(LeaderboardRow::getUserId).toList();
	}

	@Test
	void outsiderGets404LikeARandomGroup() {
		ResponseStatusException outsider = assertThrows(ResponseStatusException.class,
				() -> service.leaderboard(group.getId(), friend.getId(), Which.CURRENT));
		ResponseStatusException random = assertThrows(ResponseStatusException.class,
				() -> service.leaderboard(UUID.randomUUID(), owner.getId(), Which.CURRENT));

		for (ResponseStatusException e : List.of(outsider, random)) {
			assertEquals(404, e.getStatusCode().value());
			assertEquals("Group not found", e.getReason()); // GroupService.details() says the same
		}
	}

	@Test
	void currentAndPreviousPickDifferentRuns() {
		memberRepository.saveAndFlush(new GroupMember(group.getId(), friend.getId(), Role.MEMBER));
		runFor(owner, "2026-06-09T12:00:00Z", 1); // this week (Tue)
		runFor(friend, "2026-06-03T12:00:00Z", 2); // last week (Wed)

		Leaderboard current = service.leaderboard(group.getId(), owner.getId(), Which.CURRENT);
		Leaderboard previous = service.leaderboard(group.getId(), owner.getId(), Which.PREVIOUS);

		// Mon 2026-06-08 00:00 CDT to Mon 2026-06-15 00:00 CDT
		assertEquals(new Range(Instant.parse("2026-06-08T05:00:00Z"), Instant.parse("2026-06-15T05:00:00Z")),
				current.week());
		assertEquals(CHICAGO, current.zone());
		assertEquals(List.of(owner.getId(), friend.getId()), userIds(current));
		assertEquals(List.of(1L, 0L), current.rows().stream().map(LeaderboardRow::getRunCount).toList());

		assertEquals(new Range(Instant.parse("2026-06-01T05:00:00Z"), Instant.parse("2026-06-08T05:00:00Z")),
				previous.week());
		assertEquals(List.of(friend.getId(), owner.getId()), userIds(previous));
		assertEquals(List.of(1L, 0L), previous.rows().stream().map(LeaderboardRow::getRunCount).toList());
	}

	@Test
	void springBeanUsesTheConfiguredZoneAndTheRealClock() {
		Instant before = Instant.now();
		Leaderboard board = springService.leaderboard(group.getId(), owner.getId(), Which.CURRENT);

		assertEquals(ZoneId.of("America/Chicago"), board.zone()); // from leaderboard.time-zone
		assertTrue(!board.week().start().isAfter(before) && board.week().end().isAfter(before),
				"the current week contains now: " + board.week());
		assertEquals(List.of(owner.getId()), userIds(board));
	}
}
