-- Companies, their search profiles, and what scoring decided for each profile and open notice.
--
-- New tables only, so no existing row is locked or rewritten. Rollback: a forward migration that
-- drops match, search_profile and company, in that order.

CREATE TABLE company (
    id           UUID        PRIMARY KEY,
    -- Twelve letters or digits and two check digits: the alphanumeric CNPJ of IN RFB 2.229/2024,
    -- of which the all-digit form is a special case. Cnpj normalises to this shape.
    cnpj         VARCHAR(14) NOT NULL UNIQUE,
    primary_cnae TEXT        NOT NULL,
    state        VARCHAR(2)  NOT NULL,

    CONSTRAINT company_cnpj_shape CHECK (cnpj ~ '^[0-9A-Z]{12}[0-9]{2}$'),
    CONSTRAINT company_state_known CHECK (state IN (
        'AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA',
        'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO'))
);

CREATE TABLE search_profile (
    id            UUID        PRIMARY KEY,
    company_id    UUID        NOT NULL REFERENCES company (id) ON DELETE CASCADE,
    -- Arrays rather than child tables: a profile is read and written whole, never queried by one
    -- keyword, and a join per profile per hourly run buys nothing. Order is kept, which a set of
    -- rows would not do without another column.
    keywords      TEXT[]      NOT NULL,
    cnaes         TEXT[]      NOT NULL,
    states        TEXT[]      NOT NULL,
    -- Both or neither: a profile either has a value range or it does not.
    value_minimum NUMERIC,
    value_maximum NUMERIC,
    minimum_score INTEGER     NOT NULL,

    CONSTRAINT search_profile_states_known CHECK (states <@ ARRAY[
        'AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA',
        'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO']::TEXT[]),
    -- The domain refuses a blank keyword; a missing element is the database's way to have one.
    CONSTRAINT search_profile_keywords_complete CHECK (array_position(keywords, NULL) IS NULL),
    CONSTRAINT search_profile_cnaes_complete CHECK (array_position(cnaes, NULL) IS NULL),
    CONSTRAINT search_profile_value_range_whole
        CHECK ((value_minimum IS NULL) = (value_maximum IS NULL)),
    CONSTRAINT search_profile_value_range_ordered
        CHECK (value_minimum IS NULL OR (value_minimum >= 0 AND value_minimum <= value_maximum)),
    CONSTRAINT search_profile_minimum_score_in_range
        CHECK (minimum_score >= 0 AND minimum_score <= 100)
);

CREATE INDEX search_profile_company ON search_profile (company_id);

-- One row per procurement and profile pair that scoring decided to keep: a MATCHED pair to show,
-- or a POTENTIAL pair below its threshold that enrichment could lift over it (ADR 0017). The id is
-- derived from the pair, so re-scoring is an upsert.
CREATE TABLE match (
    id                         UUID        PRIMARY KEY,
    procurement_control_number VARCHAR(64) NOT NULL
        REFERENCES procurement (control_number) ON DELETE CASCADE,
    profile_id                 UUID        NOT NULL REFERENCES search_profile (id) ON DELETE CASCADE,
    status                     VARCHAR(16) NOT NULL,
    score                      INTEGER     NOT NULL,
    -- MATCHED only: the share of the weight that could be evaluated.
    evidence_coverage          INTEGER,
    -- POTENTIAL only: the score if every pending rule fired in full.
    ceiling                    INTEGER,
    -- Derived from the reasons, and stored so the API can filter on it without reading JSON.
    provisional                BOOLEAN     NOT NULL,
    -- The breakdown, one object per rule. JSONB because it is read whole and never queried into.
    reasons                    JSONB       NOT NULL,
    evaluated_at               TIMESTAMPTZ NOT NULL,

    CONSTRAINT match_one_row_per_pair UNIQUE (procurement_control_number, profile_id),
    CONSTRAINT match_status_known CHECK (status IN ('MATCHED', 'POTENTIAL')),
    CONSTRAINT match_score_in_range CHECK (score >= 0 AND score <= 100),
    -- Every comparison is guarded by IS NOT NULL, because a CHECK that evaluates to NULL passes:
    -- "ceiling BETWEEN score AND 100" on a NULL ceiling would let a potential match in without one.
    CONSTRAINT match_fields_follow_status CHECK (
        (status = 'MATCHED'
            AND evidence_coverage IS NOT NULL AND evidence_coverage BETWEEN 0 AND 100
            AND ceiling IS NULL)
        OR (status = 'POTENTIAL'
            AND evidence_coverage IS NULL
            AND ceiling IS NOT NULL AND ceiling BETWEEN score AND 100)),
    CONSTRAINT match_reasons_is_a_list CHECK (jsonb_typeof(reasons) = 'array')
);

-- The API lists a profile's matches best first; enrichment orders its candidates by the best
-- score any profile gives a procurement, which the unique constraint's index already serves.
CREATE INDEX match_profile_status_score ON match (profile_id, status, score DESC);

COMMENT ON TABLE match IS
    'Scored pairs worth keeping: MATCHED to show, POTENTIAL to aim enrichment. Written by radar-api.';
