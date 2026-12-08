-- API keys for companies, and what users said about their matches.
--
-- New tables only. Rollback: a forward migration that drops feedback and api_key.

-- A key is shown to its company once, when it is issued, and only its SHA-256 is kept: a copy of
-- this table is not a copy of anybody's credentials. Issuing a new key revokes the old ones, so a
-- company has one working key at a time and rotation is one call.
CREATE TABLE api_key (
    id         UUID        PRIMARY KEY,
    company_id UUID        NOT NULL REFERENCES company (id) ON DELETE CASCADE,
    key_hash   CHAR(64)    NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,

    CONSTRAINT api_key_hash_is_sha256 CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT api_key_revoked_after_created CHECK (revoked_at IS NULL OR revoked_at >= created_at)
);

CREATE INDEX api_key_company ON api_key (company_id);

-- Append only: a change of mind is a second row. No foreign key to match, on purpose: a match row
-- is removed when the pair stops matching and comes back under the same derived id when it
-- matches again, and the user's verdict should come back with it rather than be lost.
CREATE TABLE feedback (
    id       UUID        PRIMARY KEY,
    match_id UUID        NOT NULL,
    verdict  VARCHAR(16) NOT NULL,
    given_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT feedback_verdict_known CHECK (verdict IN ('RELEVANT', 'NOT_RELEVANT'))
);

CREATE INDEX feedback_match ON feedback (match_id, given_at);
