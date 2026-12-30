package com.runloop.group;

import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository.MemberView;
import com.runloop.group.GroupService.GroupDetails;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP side of run groups. Every endpoint needs a bearer token (deny by default), and the
 * user always comes from the token's sub. Rules and errors live in GroupService.
 */
@RestController
@RequestMapping("/api/groups")
public class GroupController {

	private final GroupService groupService;

	public GroupController(GroupService groupService) {
		this.groupService = groupService;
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
