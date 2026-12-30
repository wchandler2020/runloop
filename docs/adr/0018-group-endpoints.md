# ADR 0018: Group endpoints

Date: 2026-12-29
Status: Accepted

## Context
Step 5a built the run group tables, entities, repositories and invite
codes (ADR 0017). Step 5b exposes them over HTTP, in two parts:
GroupService with service tests, then GroupController with leave() and
HTTP tests. All endpoints need a bearer token (deny by default), and the
user always comes from the token's sub.

## Decision
- Endpoints (GroupController, /api/groups):
  - POST /api/groups {name} → 201: create a group, caller is OWNER
  - POST /api/groups/join {code} → 200: join as MEMBER
  - GET /api/groups → my groups (owned or joined), by name
  - GET /api/groups/{id} → the group and its members
  - DELETE /api/groups/{id}/members/me → 204: leave
- create() uses one TransactionTemplate transaction per attempt, with
  the retry loop outside it, at most 5 attempts (MAX_ATTEMPTS):
  - each attempt saves the group and its OWNER row (saveAndFlush), and
    the two commit or roll back together
  - why: Postgres aborts a transaction after a failed INSERT, so nothing
    more can run in it. A taken invite code can't be retried inside the
    same transaction
  - create() must never be called inside @Transactional: every attempt
    would join the outer transaction, and the first collision would doom
    it. The Javadoc says so
  - after 5 taken codes in a row: IllegalStateException (a 500). At
    ~1 in 10^11 per attempt that means a bug, not bad luck
- Constraint → status mapping (by constraint name, as users_email_key →
  409 in ADR 0007):
  - run_groups_invite_code_key → retry with a new code; the client never
    sees it
  - run_groups_name_length → 400 "Group name must be 1 to 60 characters"
  - run_groups_owner_id_fkey (create) and group_members_user_id_fkey
    (join) → 401 "User no longer exists": a valid token for a deleted
    account, as runs_user_id_fkey in RunService (ADR 0013)
  - group_members_group_user_key → 409 "Already a member"
  - group_members_group_id_fkey → 404 "No group with this code": the
    group was deleted between the lookup and the join
  - anything else is rethrown (a 500): an unexpected violation is a bug
- Request validation comes first: CreateGroupRequest has @NotBlank
  @Size(max = 60), JoinGroupRequest has @NotBlank (400 with the errors
  map, ADR 0008). The DB CHECK is the backstop
- Join matches the code ignoring case and surrounding spaces (strip,
  uppercase); an unknown code is 404 "No group with this code"
- 404, not 403, for outsiders: GET /api/groups/{id} and leave give a
  group the caller isn't in the same 404 "Group not found" as a group
  that doesn't exist, so the response never confirms it exists (as for
  runs, ADR 0014). details() checks membership before loading the group
- Every member sees the invite code (GroupResponse.inviteCode), so
  anyone in the group can invite friends without asking the owner. A
  leaked code is fixed by rotation (later, ADR 0017), not by hiding it
- Member lists show display names only: {userId, displayName, role,
  joinedAt}, no emails (data minimization). findMemberViews selects only
  those columns, joining users by id in one JPQL query (a closed
  projection, like RunSummary). The HTTP test scans the whole response
  body for "@x.com" and "email", so an email added anywhere fails it
- Leaving:
  - the owner can't leave: 409 "The owner can't leave the group". The
    group would have no owner, and owner_id would still point at them
  - leave() reads the role from the membership row it is about to
    delete, with no extra query for the group
  - the path is /members/me: a client can only remove itself. Removing
    other members (by the owner) would be a separate endpoint with its
    own rule
- myRole in GroupResponse is derived from owner_id (OWNER if it is the
  caller, else MEMBER), with no extra query. It relies on the ADR 0017
  invariant that owner_id and the OWNER row always agree
- GroupService has a second, public constructor that takes a
  Supplier<String> of invite codes. Tests script it to cause real code
  collisions on demand. It is public only because the Testcontainers
  tests live in com.runloop (TestcontainersConfiguration is
  package-private); application code uses the @Autowired constructor
- Tests:
  - GroupServiceTest (real Postgres) runs with no test-managed
    transaction (no @Transactional, not @DataJpaTest), so each attempt
    really commits or rolls back; rows are cleaned explicitly. It covers
    create, retry after a taken code (no half-made group left behind),
    giving up after 5, bad names, join (unknown, case and spaces,
    twice), details for members and outsiders
  - GroupControllerTest (MockMvc, real tokens) covers every endpoint,
    401 without a token, validation, the outsider 404 with the same body
    as a random id, no emails, the three leave outcomes, and a valid
    token for a deleted account on create and on join (both 401, from
    run_groups_owner_id_fkey and group_members_user_id_fkey)
  - not covered: group_members_group_id_fkey → 404. It needs the group
    to be deleted between the code lookup and the INSERT, a real race
- Live check on the dev DB: create (201, OWNER), join as a second user
  with the code in lowercase (200, MEMBER), details as the member (200,
  both members by display name, no email)

## Alternatives considered
- One transaction for the whole create(), retrying inside it: rejected.
  Postgres aborts the transaction after the first failed INSERT.
- Savepoints (a nested transaction per attempt): rejected. Harder to get
  right with JPA, for the same result as a transaction per attempt.
- Checking existsByInviteCode before inserting: rejected as the only
  guard. It still races; the unique constraint decides.
- 403 for groups the caller isn't in: rejected. It confirms the group
  exists.
- Showing the invite code to the owner only: rejected. Members would
  have to ask the owner to invite anyone.
- Including emails in the member list: rejected. Anyone with a leaked
  code could join and collect them.
- Letting the owner leave and deleting the group, or passing ownership
  to the oldest member: rejected for now. Deleting surprises members;
  transfer needs its own rules and endpoint.
- Reading myRole from the membership rows: rejected. An extra query per
  request for a value owner_id already gives.
- A package-private test constructor: rejected. The tests can't reach
  it from com.runloop without making TestcontainersConfiguration public.

## Consequences
- A group can never be half-made (a group without its OWNER row), even
  when an attempt fails.
- Future code that needs "create a group and do X" atomically can't wrap
  create() in a transaction; it needs a different design.
- An owner who wants out must delete their account (which deletes the
  group, ADR 0017) until ownership transfer exists.
- myRole and the owner's 409 both depend on owner_id and the OWNER row
  agreeing; the partial unique index from ADR 0017 would make that a DB
  guarantee.
- No rate limit on join yet: codes can be guessed at full request speed
  (31^8 makes that slow, not impossible).
- @Size(max = 60) counts UTF-16 units, the DB CHECK counts code points:
  a name of more than 30 emoji passes the CHECK but is rejected by
  @Size with a 400. Stricter, never looser.
- Renaming any translated constraint in a later migration would turn
  its status into a 500. Tests catch that for all of them except
  group_members_group_id_fkey, which stays untested until a race can be
  staged.
