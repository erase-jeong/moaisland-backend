CREATE TABLE IF NOT EXISTS families (
    id uuid PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS family_accounts (
    family_id uuid PRIMARY KEY REFERENCES families(id),
    device_hash text UNIQUE NOT NULL,
    pin_hash text NOT NULL,
    parent_hash text,
    parent_until timestamptz,
    failed_attempts int NOT NULL DEFAULT 0,
    retry_at timestamptz,
    revision bigint NOT NULL DEFAULT 1,
    state jsonb NOT NULL,
    CHECK ((state->>'spending')::bigint >= 0 AND (state->>'savings')::bigint >= 0)
);
CREATE TABLE IF NOT EXISTS ledger (
    family_id uuid NOT NULL REFERENCES families(id),
    entry_id uuid NOT NULL,
    revision bigint NOT NULL,
    entry jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (family_id, entry_id),
    UNIQUE (family_id, revision)
);

-- Each family can pair one child device. Raw codes and device cookies stay off disk.
ALTER TABLE family_accounts ADD COLUMN IF NOT EXISTS child_hash text UNIQUE;
ALTER TABLE family_accounts ADD COLUMN IF NOT EXISTS invite_hash text UNIQUE;
ALTER TABLE family_accounts ADD COLUMN IF NOT EXISTS invite_until timestamptz;

-- Receipts advance sync revision but do not invalidate a pending monetary decision.
ALTER TABLE family_accounts ADD COLUMN IF NOT EXISTS last_change bigint;

-- Friend credentials are distinct from device pairing credentials.
CREATE TABLE IF NOT EXISTS friend_codes (
    owner_id uuid PRIMARY KEY REFERENCES families(id),
    code_digest text UNIQUE NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS friendships (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES families(id),
    guest_id uuid NOT NULL REFERENCES families(id),
    accepted boolean NOT NULL DEFAULT false,
    owner_ok boolean NOT NULL DEFAULT false,
    guest_ok boolean NOT NULL DEFAULT false,
    owner_read bigint NOT NULL DEFAULT 0,
    guest_read bigint NOT NULL DEFAULT 0,
    blocked boolean NOT NULL DEFAULT false,
    CHECK(owner_id <> guest_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS friend_pair
    ON friendships (LEAST(owner_id,guest_id), GREATEST(owner_id,guest_id));
CREATE INDEX IF NOT EXISTS friend_owner ON friendships(owner_id);
CREATE INDEX IF NOT EXISTS friend_guest ON friendships(guest_id);
CREATE TABLE IF NOT EXISTS friend_messages (
    id bigserial PRIMARY KEY,
    room uuid NOT NULL REFERENCES friendships(id) ON DELETE CASCADE,
    sender uuid NOT NULL REFERENCES families(id),
    nonce uuid NOT NULL,
    body varchar(300) NOT NULL,
    sticker boolean NOT NULL DEFAULT false,
    sent_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (room,sender,nonce)
);
CREATE INDEX IF NOT EXISTS friend_timeline ON friend_messages(room,id DESC);
CREATE TABLE IF NOT EXISTS friend_alerts (
    room uuid PRIMARY KEY REFERENCES friendships(id),
    recipient uuid NOT NULL REFERENCES families(id),
    excerpt varchar(300) NOT NULL,
    reported_at timestamptz NOT NULL DEFAULT now(),
    reviewed boolean NOT NULL DEFAULT false
);
