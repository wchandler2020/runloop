package com.runloop.group;

import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository.MemberView;
import com.runloop.group.GroupMemberRepository.LeaderboardRow;
import com.runloop.group.GroupService.GroupDetails;
import com.runloop.group.LeaderboardService.Leaderboard;
import com.runloop.group.LeaderboardWeek.Which;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * HTTP side of run groups. Every endpoint needs a bearer token (deny by default), and the
 * user always comes from the token's sub. Rules and errors live in GroupService.
 */
@RestController
@RequestMapping("/api/groups")
public class GroupController {

	private final GroupService groupService;
	private final LeaderboardService leaderboardService;

	public GroupController(GroupService groupService, LeaderboardService leaderboardService) {
		this.groupService = groupService;
		this.leaderboardService = leaderboardService;
	}

	/** Body of POST /api/groups. The DB CHECK run_groups_name_length backs this up. */
	public record CreateGroupRequest(@NotBlank @Size(max = 60) String name) {
	}

	/** Body of POST /api/groups/join. Matched ignoring case and surrounding spaces. */
	public record JoinGroupRequest(@NotBlank String code) {
	}

	/**
	 * A group as its members see it. Every member sees the invite code, so anyone in the
	 * group can invite friends (5b decision). myRole is the caller's role in this group.
	 */
	public record GroupResponse(UUID id, String name, String inviteCode, UUID ownerId, Instant createdAt,
			Role myRole) {

		static GroupResponse from(RunGroup group, UUID me) {
			// owner_id and the OWNER row always agree (written together, ADR 0017)
			Role myRole = group.getOwnerId().equals(me) ? Role.OWNER : Role.MEMBER;
			return new GroupResponse(group.getId(), group.getName(), group.getInviteCode(), group.getOwnerId(),
					group.getCreatedAt(), myRole);
		}
	}

	/** One member, display name only: no emails (5b decision). */
	public record MemberResponse(UUID userId, String displayName, Role role, Instant joinedAt) {

		static MemberResponse from(MemberView m) {
			return new MemberResponse(m.getUserId(), m.getDisplayName(), m.getRole(), m.getJoinedAt());
		}
	}

	/** GET /api/groups/{id}: the group plus its members, earliest first. */
	public record GroupDetailsResponse(GroupResponse group, List<MemberResponse> members) {
	}

	/** One leaderboard row: display name only, no emails (5b decision). Ties share a rank. */
	public record LeaderboardRowResponse(long rank, UUID userId, String displayName, double totalDistanceM,
			long runCount) {

		static LeaderboardRowResponse from(LeaderboardRow r) {
			return new LeaderboardRowResponse(r.getRank(), r.getUserId(), r.getDisplayName(), r.getTotalDistanceM(),
					r.getRunCount());
		}
	}

	/**
	 * GET /api/groups/{id}/leaderboard: the week [weekStart, weekEnd) and its ranked rows.
	 * timeZone (an IANA ID) says where Monday 00:00 was measured, so the app can label the week.
	 */
	public record LeaderboardResponse(Instant weekStart, Instant weekEnd, String timeZone,
			List<LeaderboardRowResponse> rows) {

		static LeaderboardResponse from(Leaderboard board) {
			return new LeaderboardResponse(board.week().start(), board.week().end(), board.zone().getId(),
					board.rows().stream().map(LeaderboardRowResponse::from).toList());
		}
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public GroupResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateGroupRequest request) {
		UUID me = userId(jwt);
		return GroupResponse.from(groupService.create(me, request.name()), me);
	}

	@PostMapping("/join")
	public GroupResponse join(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody JoinGroupRequest request) {
		UUID me = userId(jwt);
		return GroupResponse.from(groupService.join(me, request.code()), me);
	}

	@GetMapping
	public List<GroupResponse> myGroups(@AuthenticationPrincipal Jwt jwt) {
		UUID me = userId(jwt);
		return groupService.myGroups(me).stream().map(g -> GroupResponse.from(g, me)).toList();
	}

	/** Only for members; anyone else gets the same 404 as a nonexistent group. Malformed id: 400. */
	@GetMapping("/{id}")
	public GroupDetailsResponse details(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		UUID me = userId(jwt);
		GroupDetails details = groupService.details(id, me);
		return new GroupDetailsResponse(GroupResponse.from(details.group(), me),
				details.members().stream().map(MemberResponse::from).toList());
	}

	/**
	 * This week's (or last week's) leaderboard, only for members: outsiders get the same 404
	 * as details(). ?week=current|previous, any case, default current; anything else is 400.
	 * The week is parsed first, so a bad parameter is 400 whether or not the caller is a member.
	 */
	@GetMapping("/{id}/leaderboard")
	public LeaderboardResponse leaderboard(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@RequestParam(defaultValue = "current") String week) {
		Which which = parseWeek(week);
		return LeaderboardResponse.from(leaderboardService.leaderboard(id, userId(jwt), which));
	}

	/**
	 * The ?week= value as a Which. A String, not an enum parameter, because Spring's enum
	 * binding is case-sensitive: ?week=current would not match CURRENT (5c decision).
	 */
	static Which parseWeek(String week) {
		return switch (week.toLowerCase(Locale.ROOT)) {
			case "current" -> Which.CURRENT;
			case "previous" -> Which.PREVIOUS;
			default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"week must be \"current\" or \"previous\"");
		};
	}

	/** Leave the group. "me" in the path: a user can only remove themselves. */
	@DeleteMapping("/{id}/members/me")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		groupService.leave(id, userId(jwt));
	}

	private static UUID userId(Jwt jwt) {
		return UUID.fromString(jwt.getSubject());
	}
}
