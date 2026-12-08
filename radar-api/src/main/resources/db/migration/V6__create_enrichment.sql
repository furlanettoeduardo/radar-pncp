-- The enrichment cache: what a model concluded about a notice text, and which texts it refused.
--
-- Keyed by the text, not by the procurement. The model reads the object description and nothing
-- else, so two procurements with the same text are one question, and PNCP editing a metadata field
-- is no question at all. The key is SHA-256 over the UTF-8 text, the same value EnrichmentKey
-- computes in Java and encode(sha256(convert_to(object_description, 'UTF8')), 'hex') computes here;
-- JdbcEnrichmentRepositoryIT holds the two together. See ADR 0007 and ADR 0015.
--
-- In PostgreSQL rather than the DynamoDB table the architecture once drew: it is a few thousand
-- small rows a year, it is joined to procurement by the queries that pick work and the ones that
-- will score it, and a second store would be a second client in a 256 MB heap. See ADR 0015.
--
-- New tables only, so no existing row is locked or rewritten. Rollback: a forward migration that
-- drops the four tables; nothing else references them.

CREATE TABLE enrichment (
    text_hash      CHAR(64)         NOT NULL,
    -- Raised whenever the prompt or the answer format changes. An answer to an old question is not
    -- an answer to the new one, so it is part of the key rather than a column beside it.
    prompt_version INTEGER          NOT NULL,
    segment        VARCHAR(40)      NOT NULL,
    -- DOUBLE PRECISION because the domain holds a double. NUMERIC would round 0.875 on the way in
    -- or out depending on its scale, and a cached value that differs from the one served is a bug
    -- nobody would see.
    confidence     DOUBLE PRECISION NOT NULL,
    -- Which model answered, so a bad batch can be found and redone without guessing.
    model          TEXT             NOT NULL,
    generated_at   TIMESTAMPTZ      NOT NULL,

    PRIMARY KEY (text_hash, prompt_version),
    CONSTRAINT enrichment_text_hash_is_sha256 CHECK (text_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT enrichment_prompt_version_positive CHECK (prompt_version >= 1),
    -- ProcurementSegment, closed on purpose (ADR 0004). SchemaConstraintsIT keeps this list and the
    -- enum equal in both directions.
    CONSTRAINT enrichment_segment_known CHECK (segment IN (
        'CIVIL_WORKS', 'CONSTRUCTION_MATERIALS', 'IT_SERVICES', 'IT_HARDWARE', 'OFFICE_SUPPLIES',
        'FOOD_AND_CATERING', 'HEALTHCARE_SUPPLIES', 'VEHICLES_AND_FLEET',
        'CLEANING_AND_MAINTENANCE', 'FURNITURE', 'EDUCATION_AND_TEACHING_MATERIALS',
        'SECURITY_SERVICES', 'ENERGY_AND_UTILITIES', 'PROFESSIONAL_SERVICES', 'OTHER')),
    CONSTRAINT enrichment_confidence_in_range CHECK (confidence >= 0 AND confidence <= 1),
    CONSTRAINT enrichment_model_not_blank CHECK (btrim(model) <> '')
);

-- A text the model looked at and gave no usable answer for. Remembered so that the same refusal is
-- never paid for twice; cleared only by raising the prompt version.
CREATE TABLE enrichment_decline (
    text_hash      CHAR(64)    NOT NULL,
    prompt_version INTEGER     NOT NULL,
    reason         TEXT        NOT NULL,
    declined_at    TIMESTAMPTZ NOT NULL,

    PRIMARY KEY (text_hash, prompt_version),
    CONSTRAINT enrichment_decline_text_hash_is_sha256 CHECK (text_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT enrichment_decline_prompt_version_positive CHECK (prompt_version >= 1),
    CONSTRAINT enrichment_decline_reason_not_blank CHECK (btrim(reason) <> '')
);

-- Unusable answers per text: cut off, outside the schema, or rejected for their content. Counted
-- rather than remembered as a decline, because one occurrence cannot tell a bad text from this
-- service's own misconfiguration; ProcurementEnrichment declines the text after the third.
CREATE TABLE enrichment_failure (
    text_hash      CHAR(64)    NOT NULL,
    prompt_version INTEGER     NOT NULL,
    attempts       INTEGER     NOT NULL,
    last_reason    TEXT        NOT NULL,
    last_failed_at TIMESTAMPTZ NOT NULL,

    PRIMARY KEY (text_hash, prompt_version),
    CONSTRAINT enrichment_failure_text_hash_is_sha256 CHECK (text_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT enrichment_failure_attempts_positive CHECK (attempts >= 1)
);

-- One row per model call attempted, for the rolling 24 hour ceiling. Rows older than the window are
-- deleted by the same statement that counts, so the table holds at most a day of calls.
CREATE TABLE enrichment_call (
    id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    called_at TIMESTAMPTZ NOT NULL
);

-- The ceiling counts the calls of the last 24 hours on every attempt; this is that range scan.
CREATE INDEX enrichment_call_called_at ON enrichment_call (called_at);

COMMENT ON TABLE enrichment IS
    'Classifications by notice text. Written by radar-ingestion''s enrichment job, read by radar-api.';
COMMENT ON TABLE enrichment_decline IS
    'Notice texts the model refused, so the same refusal is not paid for twice.';
COMMENT ON TABLE enrichment_failure IS
    'Unusable answers counted per notice text; the third becomes a decline.';
COMMENT ON TABLE enrichment_call IS
    'Model calls in the last 24 hours, for the cost ceiling. Pruned as it is read.';
