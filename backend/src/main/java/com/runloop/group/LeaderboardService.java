package com.runloop.group;

import com.runloop.group.GroupMemberRepository.LeaderboardRow;
import com.runloop.group.LeaderboardWeek.Range;
import com.runloop.group.LeaderboardWeek.Which;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Weekly group leaderboards. Picks the week (LeaderboardWeek, from the injected Clock and
 * leaderboard.time-zone) and lets Postgres rank the members (findLeaderboard).
 *
 * Separate from GroupService so GroupService's constructors (and GroupServiceTest) stay as
 * they are. The price: the outsider 404 is written here too, and must stay identical to
 * GroupService's (ADR 0018). GroupControllerTest compares the two response bodies.
 */
@Service
public class LeaderboardService {

	private final GroupMemberRepository memberRepository;
	private final Clock clock;
	private final ZoneId zone;

	/** Spring passes the Clock bean (ClockConfig) and the zone property; tests pass fixed ones. */
	public LeaderboardService(GroupMemberRepository memberRepository, Clock clock,
			@Value("${leaderboard.time-zone}") ZoneId zone) {
		this.memberRepository = memberRepository;
		this.clock = clock;
		this.zone = zone;
	}

	/** One week's leaderboard: the week, the zone it is measured in, and the ranked rows. */
	public record Leaderboard(Range week, ZoneId zone, List<LeaderboardRow> rows) {
	}

	/**
	 * Only for members: anyone else gets the same 404 as a group that doesn't exist, so the
	 * response never confirms it exists (ADR 0018). Membership is checked before anything
	 * else is computed or read.
	 */
	public Leaderboard leaderboard(UUID groupId, UUID userId, Which which) {
		if (!memberRepository.existsByGroupIdAndUserId(groupId, userId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
		}
		Range week = LeaderboardWeek.of(clock, zone, which);
		return new Leaderboard(week, zone, memberRepository.findLeaderboard(groupId, week.start(), week.end()));
	}
}
