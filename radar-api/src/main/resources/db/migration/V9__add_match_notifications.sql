-- Match digests by email (ADR 0023): where a company wants them, and which matches it was told about.
--
-- A nullable column without a default is a catalogue change in PostgreSQL, so adding it rewrites no
-- row of company; the new table is empty. Rollback: a forward migration that drops
-- match_notification and the column.

-- Shape only, mirroring EmailAddress: one @, something on each side, a dot in the domain, no
-- blanks, control characters or header delimiters, at most 64 characters before the @ and 254 in
-- all. NULL means the company receives nothing, which is also how it stops receiving. A row that
-- passes here and not EmailAddress (a blank PostgreSQL's locale does not class as one) is skipped
-- by the notification run rather than failing it.
ALTER TABLE company ADD COLUMN notification_email TEXT;
ALTER TABLE company ADD CONSTRAINT company_notification_email_shape CHECK (
    notification_email IS NULL
    OR (length(notification_email) <= 254
        AND position('@' IN notification_email) <= 65
        AND notification_email ~ '^[^][@[:space:][:cntrl:],;<>"()\\]+@[^][@[:space:][:cntrl:],;<>"()\\.]+(\.[^][@[:space:][:cntrl:],;<>"()\\.]+)+$'));

-- One row per match a delivered digest accounted for. No foreign key to match, on purpose, like
-- feedback: a match row is removed when its pair stops matching and comes back under the same
-- derived id when it matches again, and a company told once must not be told again. The company
-- reference is there so deleting a company takes its history with it.
CREATE TABLE match_notification (
    match_id    UUID        PRIMARY KEY,
    company_id  UUID        NOT NULL REFERENCES company (id) ON DELETE CASCADE,
    notified_at TIMESTAMPTZ NOT NULL
);

-- Deleting a company scans this table for its rows; the index keeps that from being a full scan.
CREATE INDEX match_notification_company ON match_notification (company_id);

COMMENT ON TABLE match_notification IS
    'Matches a delivered digest accounted for, so none is sent twice. Written by radar-api.';
