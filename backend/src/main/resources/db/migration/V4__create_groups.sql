-- Run groups: friends who share runs. Every constraint is named, because the app
-- translates violations by constraint name (e.g. group_members_group_user_key -> 409).

CREATE TABLE run_groups (
    id          uuid        NOT NULL DEFAULT gen_random_uuid(),
    name        text        NOT NULL,
    -- Whoever holds the code may join (it is the permission), so the app generates it with SecureRandom
    invite_code text        NOT NULL,
    owner_id    uuid        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT run_groups_pkey             PRIMARY KEY (id),
    CONSTRAINT run_groups_invite_code_key  UNIQUE (invite_code),
    -- Deleting the owner's account deletes the group (and, below, every membership in it)
    CONSTRAINT run_groups_owner_id_fkey    FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE,
    -- 1 to 60 characters, and not only spaces
    CONSTRAINT run_groups_name_length      CHECK (char_length(name) BETWEEN 1 AND 60 AND btrim(name) <> '')
);

CREATE TABLE group_members (
    id         uuid        NOT NULL DEFAULT gen_random_uuid(),
    group_id   uuid        NOT NULL,
    user_id    uuid        NOT NULL,
    role       text        NOT NULL,
    joined_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT group_members_pkey           PRIMARY KEY (id),
    CONSTRAINT group_members_group_id_fkey  FOREIGN KEY (group_id) REFERENCES run_groups (id) ON DELETE CASCADE,
    CONSTRAINT group_members_user_id_fkey   FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT group_members_role_valid     CHECK (role IN ('OWNER', 'MEMBER')),
    -- One membership per user per group; its index (group_id first) also serves "members of a group"
    CONSTRAINT group_members_group_user_key UNIQUE (group_id, user_id)
);

-- "My groups", and the user_id lookups that deleting a user (ON DELETE CASCADE) does.
-- Postgres doesn't index foreign-key columns by itself (ADR 0012).
CREATE INDEX group_members_user_idx ON group_members (user_id);
-- The owner_id lookups that deleting a user does
CREATE INDEX run_groups_owner_idx ON run_groups (owner_id);
