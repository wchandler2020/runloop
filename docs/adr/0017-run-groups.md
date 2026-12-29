# ADR 0017: Run groups (schema, entities, repositories, invite codes)

Date: 2026-12-29
Status: Accepted

## Context
Run groups let friends share runs. Step 5a builds the data layer only,
in three parts: migration V4 with the RunGroup and GroupMember entities,
the repositories with constraint tests, and InviteCodes. Endpoints come
in 5b. Anyone who has a group's invite code can join it.

## Decision
- V4__create_groups.sql creates two tables:
  - run_groups: id, name, invite_code, owner_id → users, created_at
  - group_members: id, group_id → run_groups, user_id → users,
    role ('OWNER' or 'MEMBER'), joined_at
- Every constraint is named in the migration, including the primary
  keys: run_groups_pkey, run_groups_invite_code_key,
  run_groups_owner_id_fkey, run_groups_name_length, group_members_pkey,
  group_members_group_id_fkey, group_members_user_id_fkey,
  group_members_role_valid, group_members_group_user_key
  (UNIQUE (group_id, user_id))
- run_groups_name_length allows 1 to 60 characters and rejects a name
  made only of spaces
- Indexes: group_members_user_idx (user_id) for "my groups" and for
  deleting a user; run_groups_owner_idx (owner_id) for deleting a user.
  Postgres doesn't index foreign-key columns by itself (ADR 0012). The
  UNIQUE (group_id, user_id) index already serves "members of a group"
- Every foreign key is ON DELETE CASCADE:
  - deleting a user deletes their memberships
  - deleting a group's owner deletes the group, and with it every
    member's membership
  - deleting a group deletes its memberships
- Entities follow Run (ADR 0012): owner, group and user ids are plain
  UUID columns with no @ManyToOne, and updatable = false. created_at and
  joined_at are read-only, set by Postgres. Getters only
- Role is the enum GroupMember.Role, stored as text with
  @Enumerated(EnumType.STRING), never ORDINAL. The DB CHECK
  group_members_role_valid allows only 'OWNER' and 'MEMBER', so the
  rule holds even for hand-written SQL
- The owner is stored twice: run_groups.owner_id and an OWNER row in
  group_members. owner_id answers "who owns this group" without a
  query; the OWNER row makes "my groups" and the member list one query
  each, with no special case for the owner. 5b must write the group and
  its OWNER membership in one transaction, so there's never a group
  without an owner row
- Repositories:
  - RunGroupRepository: findByInviteCode, existsByInviteCode, and
    findGroupsOfUser (one JPQL query over memberships, ordered by name,
    then id)
  - GroupMemberRepository: findByGroupIdOrderByJoinedAt,
    findByGroupIdAndUserId (a user's role), existsByGroupIdAndUserId
    (the access check)
- The invite code is the authorization to join: whoever holds the code
  may join, with no approval step, just like a bearer token. So:
  - InviteCodes.generate() picks 8 characters from a 31-character
    alphabet (digits 2-9 and A-Z without 0/O, 1/I/L), each uniformly
    with SecureRandom.nextInt(31): 31^8 ≈ 8.5 × 10^11 codes
  - SecureRandom, not Random: Random's next values can be worked out
    from a few earlier ones, so one code could reveal the next
  - the codes are uppercase only, so case never matters to the person
    typing one
  - uniqueness comes from run_groups_invite_code_key, not from chance
- Named constraints will be translated to HTTP responses in 5b, the
  same way as users_email_key → 409 (ADR 0007):
  - group_members_group_user_key → 409 (already a member)
  - run_groups_name_length → 400
  - run_groups_invite_code_key → generate a new code and retry inside
    the service; the client never sees it
- Tests: GroupRepositoryTest (Testcontainers) checks the save and
  reload, both cascades (owner and member), "my groups", and the names
  of the three constraints 5b will translate: group_members_group_user_key,
  run_groups_invite_code_key and run_groups_name_length, read exactly as
  the code will read them. InviteCodesTest checks length, alphabet,
  10,000 unique draws and that every character is used
- V4 has been applied to the dev DB (2026-12-28) and is frozen

## Alternatives considered
- Owner only in run_groups.owner_id, with no OWNER membership row:
  rejected. Every "my groups" and member-list query would need a
  special case for the owner.
- Owner only as the OWNER membership, with no owner_id column:
  rejected for now. "Who owns this group" would need a query, and the
  DB couldn't guarantee exactly one owner per group.
- @ManyToOne relations: rejected, as for runs (ADR 0012): the foreign
  keys guarantee integrity, and listing members would risk N+1 queries.
- A role stored as an ordinal or a Postgres enum type: rejected. An
  ordinal changes meaning if the Java enum is reordered; text with a
  CHECK is readable and easy to extend in a new migration.
- java.util.Random or UUIDs as invite codes: rejected. Random is
  predictable, and a UUID is too long to read aloud or type.
- A format CHECK on invite_code (the alphabet as a regex): rejected.
  Changing the alphabet would then need a migration.

## Consequences
- Joining needs no approval, so a leaked code lets anyone in until it
  changes. Rate-limiting join attempts (against guessing) and code
  rotation by the owner (against leaks) come later.
- Owner and OWNER row can disagree if any code path writes only one of
  them; the transaction in 5b is the only guard. Transferring ownership
  must update both.
- The DB doesn't prevent a second OWNER row in the same group: only the
  service's code does. A partial unique index in a future migration
  would, e.g. CREATE UNIQUE INDEX ... ON group_members (group_id)
  WHERE role = 'OWNER'.
- Deleting an account deletes every group it owns, for all members,
  with no undo or ownership transfer.
- Constraint names are now part of the code's contract: renaming one in
  a later migration would silently turn a 409 or 400 into a 500. Only
  the three names above are checked by tests; the others
  (group_members_role_valid, the foreign keys, the primary keys) are
  not, and need a test if code ever starts translating them.
- The 60-character limit counts Unicode code points (char_length), not
  bytes.
