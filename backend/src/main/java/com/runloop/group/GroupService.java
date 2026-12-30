package com.runloop.group;

import com.runloop.group.GroupMember.Role;
import com.runloop.group.GroupMemberRepository.MemberView;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Run group rules: creating (with a fresh invite code), joining by code, listing and
 * viewing groups. Errors are ResponseStatusExceptions, which GlobalExceptionHandler's base
 * class turns into ProblemDetails (as in AuthService).
 *
 * DB constraints are translated by name (ADR 0017), the same way as users_email_key (ADR 0007).
 */
@Service
public class GroupService {

	/** Attempts at a free invite code. A collision is ~1 in 10^11 per attempt; 5 in a row means a bug. */
	static final int MAX_ATTEMPTS = 5;

	private final RunGroupRepository groupRepository;
	private final GroupMemberRepository memberRepository;
	private final TransactionTemplate transactionTemplate;
	private final Supplier<String> inviteCodes;

	/** Used by Spring: real, random invite codes. */
	@Autowired
	public GroupService(RunGroupRepository groupRepository, GroupMemberRepository memberRepository,
			TransactionTemplate transactionTemplate) {
		this(groupRepository, memberRepository, transactionTemplate, InviteCodes::generate);
	}

	/**
	 * For tests, which script the codes to cause collisions on demand. Public only because
	 * the Testcontainers tests live in com.runloop; application code uses the constructor above.
	 */
	public GroupService(RunGroupRepository groupRepository, GroupMemberRepository memberRepository,
			TransactionTemplate transactionTemplate, Supplier<String> inviteCodes) {
		this.groupRepository = groupRepository;
		this.memberRepository = memberRepository;
		this.transactionTemplate = transactionTemplate;
		this.inviteCodes = inviteCodes;
	}

	/** A group plus its members (display names only), for GET /api/groups/{id}. */
	public record GroupDetails(RunGroup group, List<MemberView> members) {
	}

	/**
	 * Creates a group and its OWNER membership, both or neither.
	 *
	 * Postgres aborts a transaction after a failed INSERT, so a taken invite code can't be
	 * retried inside the same transaction. Each attempt therefore gets its own transaction
	 * (TransactionTemplate): group + OWNER row commit together or roll back together, and
	 * the retry loop runs outside. This method must not be called inside another transaction,
	 * or every attempt would join it and the first failure would doom it.
	 */
	public RunGroup create(UUID ownerId, String name) {
		String cleanName = name == null ? "" : name.strip();
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			String code = inviteCodes.get();
			try {
				return transactionTemplate.execute(status -> {
					RunGroup group = groupRepository.saveAndFlush(new RunGroup(cleanName, code, ownerId));
					memberRepository.saveAndFlush(new GroupMember(group.getId(), ownerId, Role.OWNER));
					return group;
				});
			} catch (DataIntegrityViolationException e) {
				String constraint = constraintName(e);
				if ("run_groups_invite_code_key".equals(constraint)) {
					continue;
				}
				if ("run_groups_name_length".equals(constraint)) {
					throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
							"Group name must be 1 to 60 characters", e);
				}
				if ("run_groups_owner_id_fkey".equals(constraint)) {
					throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
							"User no longer exists", e);
				}
				throw e;
			}
		}
		throw new IllegalStateException("No free invite code after " + MAX_ATTEMPTS + " attempts");
	}

	/**
	 * Joins the group with this code as a MEMBER. Holding the code is the permission
	 * (ADR 0017). The code is matched case-insensitively and without surrounding spaces.
	 */
	public RunGroup join(UUID userId, String code) {
		String normalized = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
		RunGroup group = groupRepository.findByInviteCode(normalized)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No group with this code"));
		try {
			memberRepository.saveAndFlush(new GroupMember(group.getId(), userId, Role.MEMBER));
		} catch (DataIntegrityViolationException e) {
			String constraint = constraintName(e);
			if ("group_members_group_user_key".equals(constraint)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Already a member", e);
			}
			if ("group_members_group_id_fkey".equals(constraint)) { // group deleted since the lookup
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No group with this code", e);
			}
			if ("group_members_user_id_fkey".equals(constraint)) { // account deleted, token still valid
				throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User no longer exists", e);
			}
			throw e;
		}
		return group;
	}

	/** Every group the user is in, as owner or member, by name. */
	public List<RunGroup> myGroups(UUID userId) {
		return groupRepository.findGroupsOfUser(userId);
	}

	/**
	 * A group and its members, only for members. A group the user isn't in gets the same
	 * 404 as one that doesn't exist, so the response never confirms it exists (ADR 0014).
	 */
	public GroupDetails details(UUID groupId, UUID userId) {
		if (!memberRepository.existsByGroupIdAndUserId(groupId, userId)) {
			throw groupNotFound();
		}
		RunGroup group = groupRepository.findById(groupId).orElseThrow(GroupService::groupNotFound);
		return new GroupDetails(group, memberRepository.findMemberViews(groupId));
	}

	/**
	 * The user leaves the group. Not a member (or no such group): the same 404 as details().
	 * The owner can't leave: the group would have no owner (and run_groups.owner_id would
	 * still point at them). Ownership transfer comes later (ADR 0017).
	 */
	public void leave(UUID groupId, UUID userId) {
		GroupMember membership = memberRepository.findByGroupIdAndUserId(groupId, userId)
				.orElseThrow(GroupService::groupNotFound);
		if (membership.getRole() == Role.OWNER) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "The owner can't leave the group");
		}
		memberRepository.delete(membership);
	}

	private static ResponseStatusException groupNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
	}

	/** The violated DB constraint's name, or null if the cause isn't a constraint violation. */
	static String constraintName(DataIntegrityViolationException e) {
		return e.getCause() instanceof ConstraintViolationException cve ? cve.getConstraintName() : null;
	}
}
