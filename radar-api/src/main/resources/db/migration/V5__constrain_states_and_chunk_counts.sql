-- Constraints the schema should have had from the start, now that every writer is known.
--
-- Why now: discovery_chunk is written by the job AND by hand, through the backfill in
-- db/operations. A state the domain does not know -- a lowercase "sp" is enough -- used to insert
-- fine and then break pending() for every cycle after it, because a manual chunk stays pending
-- until it succeeds and this one could not even be read back into a BrazilianState. One typo
-- stopped all discovery. The schema is the only place that sees every writer, so the rule lives
-- here as well as in the enum, and SchemaConstraintsIT keeps the two lists equal in both
-- directions.
--
-- Schema only, no data change. Every constraint is added in one statement per table so that each
-- table is locked once. ADD CONSTRAINT ... CHECK takes an ACCESS EXCLUSIVE lock and validates the
-- existing rows while holding it; at this size (discovery_chunk grows by roughly 3,300 rows a year,
-- procurement by a few thousand) that is milliseconds, so NOT VALID plus a separate VALIDATE would
-- buy nothing but a second step. Revisit that trade if procurement ever grows past a few hundred
-- thousand rows.
--
-- Rollback: Flyway Community has no undo, and a deployed migration is never edited. To back out,
-- add a forward migration that drops these constraints by name:
--   ALTER TABLE <table> DROP CONSTRAINT <name>;

-- The 26 states and the Federal District, as BrazilianState names them.
ALTER TABLE discovery_chunk
    ADD CONSTRAINT discovery_chunk_state_known CHECK (state IN (
        'AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA',
        'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO')),
    -- The same rule the procurement table has had since V2, and the one DiscoveryChunk enforces.
    ADD CONSTRAINT discovery_chunk_modality_code_positive CHECK (modality_code > 0),
    ADD CONSTRAINT discovery_chunk_counts_not_negative
        CHECK ((pages_fetched IS NULL OR pages_fetched >= 0)
           AND (notices_published IS NULL OR notices_published >= 0));

ALTER TABLE discovery_coverage_gap
    ADD CONSTRAINT discovery_coverage_gap_state_known CHECK (state IN (
        'AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA',
        'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO')),
    ADD CONSTRAINT discovery_coverage_gap_modality_code_positive CHECK (modality_code > 0),
    -- A gap is resolved by a fetch that happened after it was found, never before.
    ADD CONSTRAINT discovery_coverage_gap_resolved_after_detected
        CHECK (resolved_at IS NULL OR resolved_at >= detected_at);

ALTER TABLE procurement
    ADD CONSTRAINT procurement_state_known CHECK (state IN (
        'AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA',
        'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO'));
