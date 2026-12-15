-- Accounts: an email and a password instead of a key to paste, for companies and operators alike
-- (ADR 0024).
--
-- New tables only, so no existing row is locked or rewritten. Rollback: a forward migration that
-- drops account_session and account, in that order.

CREATE TABLE account (
    id            UUID        PRIMARY KEY,
    -- Stored in lower case by the application, so one mailbox is one account.
    email         TEXT        NOT NULL UNIQUE,
    -- Algorithm, cost, salt and hash in one string, so the cost can be raised later.
    password_hash TEXT        NOT NULL,
    role          VARCHAR(16) NOT NULL,
    company_id    UUID        REFERENCES company (id) ON DELETE CASCADE,
    created_at    TIMESTAMPTZ NOT NULL,

    CONSTRAINT account_email_bounded CHECK (length(email) BETWEEN 3 AND 254),
    CONSTRAINT account_email_lower_case CHECK (email !~ '[A-Z]'),
    CONSTRAINT account_password_is_hashed CHECK (password_hash LIKE 'pbkdf2-sha512$%'),
    -- A company's account has a company, and an operator's has none. Each branch is never NULL.
    CONSTRAINT account_role_decides_company CHECK (
        (role = 'COMPANY' AND company_id IS NOT NULL)
        OR (role = 'OPERATOR' AND company_id IS NULL))
);

CREATE INDEX account_company ON account (company_id);

-- Who is signed in. The token lives in the browser's cookie and only its SHA-256 is here: a copy
-- of this table signs nobody in.
CREATE TABLE account_session (
    token_hash CHAR(64)    PRIMARY KEY,
    account_id UUID        NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT account_session_hash_is_sha256 CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT account_session_expires_after_created CHECK (expires_at > created_at)
);

CREATE INDEX account_session_account ON account_session (account_id);
