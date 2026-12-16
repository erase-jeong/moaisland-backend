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
