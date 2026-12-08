package io.github.furlanettoeduardo.radar.ingestion.persistence;

import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import io.github.furlanettoeduardo.radar.ingestion.enrichment.EnrichmentCandidates;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The PostgreSQL enrichment cache, and the query that picks what still needs a model call.
 *
 * <p>Both writes are {@code ON CONFLICT DO NOTHING}: the first answer for a key is the one kept,
 * and a second writer racing the first loses quietly instead of failing. Two answers to the same
 * question under the same prompt are interchangeable, so there is nothing to decide between them.
 *
 * <p>Candidates come in the order a classification is most likely to change something: a potential
 * match that radar-api's matching run kept, highest ceiling first; then a provisional match; then
 * the soonest to close. When the call ceiling binds, what is left unclassified is what mattered
 * least.
 *
 * <p>The candidates query computes the text hash in SQL, with the same SHA-256 over UTF-8 that
 * {@link EnrichmentKey} computes in Java, so that a text already answered is filtered out by the
 * database rather than fetched and discarded. {@code JdbcEnrichmentRepositoryIT} holds the two
 * hashes together.
 */
public final class JdbcEnrichmentRepository implements EnrichmentRepository, EnrichmentCandidates {

  private final JdbcClient jdbc;

  public JdbcEnrichmentRepository(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC repository needs a client");
  }

  @Override
  public Optional<Classification> find(EnrichmentKey key) {
    return jdbc.sql(
            """
            SELECT segment, confidence, model, generated_at
            FROM enrichment
            WHERE text_hash = :hash AND prompt_version = :version
            """)
        .param("hash", key.textHash())
        .param("version", key.promptVersion())
        .query(
            (row, rowNumber) ->
                new Classification(
                    ProcurementSegment.valueOf(row.getString("segment")),
                    Confidence.of(row.getDouble("confidence")),
                    row.getString("model"),
                    row.getObject("generated_at", OffsetDateTime.class).toInstant()))
        .optional();
  }

  @Override
  public boolean isDeclined(EnrichmentKey key) {
    return jdbc.sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM enrichment_decline WHERE text_hash = :hash AND prompt_version = :version)
            """)
        .param("hash", key.textHash())
        .param("version", key.promptVersion())
        .query(Boolean.class)
        .single();
  }

  @Override
  public void save(EnrichmentKey key, Classification classification) {
    jdbc.sql(
            """
            INSERT INTO enrichment (
              text_hash, prompt_version, segment, confidence, model, generated_at)
            VALUES (:hash, :version, :segment, :confidence, :model, :generatedAt)
            ON CONFLICT (text_hash, prompt_version) DO NOTHING
            """)
        .param("hash", key.textHash())
        .param("version", key.promptVersion())
        .param("segment", classification.segment().name())
        .param("confidence", classification.confidence().value())
        .param("model", classification.model())
        .param("generatedAt", utc(classification.generatedAt()))
        .update();
  }

  @Override
  public int recordFailure(EnrichmentKey key, String reason, Instant at) {
    // One statement, so two runs racing on one text both count, and each reads its own total.
    return jdbc.sql(
            """
            INSERT INTO enrichment_failure (
              text_hash, prompt_version, attempts, last_reason, last_failed_at)
            VALUES (:hash, :version, 1, :reason, :at)
            ON CONFLICT (text_hash, prompt_version) DO UPDATE
              SET attempts = enrichment_failure.attempts + 1,
                  last_reason = EXCLUDED.last_reason,
                  last_failed_at = EXCLUDED.last_failed_at
            RETURNING attempts
            """)
        .param("hash", key.textHash())
        .param("version", key.promptVersion())
        .param("reason", reason)
        .param("at", utc(at))
        .query(Integer.class)
        .single();
  }

  @Override
  public void recordDecline(EnrichmentKey key, String reason, Instant at) {
    jdbc.sql(
            """
            INSERT INTO enrichment_decline (text_hash, prompt_version, reason, declined_at)
            VALUES (:hash, :version, :reason, :at)
            ON CONFLICT (text_hash, prompt_version) DO NOTHING
            """)
        .param("hash", key.textHash())
        .param("version", key.promptVersion())
        .param("reason", reason)
        .param("at", utc(at))
        .update();
  }

  @Override
  public List<Procurement> pending(Instant now, int promptVersion, int limit) {
    // DISTINCT ON keeps one procurement per text: two notices with one text are one question.
    // The outer query restores the order that matters, because DISTINCT ON has to sort by the
    // hash: first a potential match, highest ceiling first, because only there can a
    // classification turn "no" into "yes" (ADR 0006, ADR 0017); then a provisional match, whose
    // score a classification can still raise; then the soonest to close.
    return jdbc.sql(
            """
            SELECT %s FROM (
              SELECT DISTINCT ON (p.text_hash) p.*
              FROM (
                SELECT procurement.*,
                       -- CHAR(64), the cache's own type, so the NOT EXISTS below can use the
                       -- primary key; compared as TEXT, the column would be cast and the index lost.
                       CAST(encode(sha256(convert_to(object_description, 'UTF8')), 'hex')
                            AS CHAR(64)) AS text_hash
                FROM procurement
                WHERE proposal_closes_at > :now
              ) p
              WHERE NOT EXISTS (
                      SELECT 1 FROM enrichment e
                      WHERE e.text_hash = p.text_hash AND e.prompt_version = :version)
                AND NOT EXISTS (
                      SELECT 1 FROM enrichment_decline d
                      WHERE d.text_hash = p.text_hash AND d.prompt_version = :version)
              ORDER BY p.text_hash, p.proposal_closes_at
            ) candidate
            LEFT JOIN LATERAL (
              SELECT max(m.ceiling) FILTER (WHERE m.status = 'POTENTIAL') AS best_ceiling,
                     max(m.score) FILTER (WHERE m.status = 'MATCHED' AND m.provisional)
                       AS best_provisional
              FROM match m
              WHERE m.procurement_control_number = candidate.control_number
            ) verdict ON TRUE
            ORDER BY verdict.best_ceiling DESC NULLS LAST,
                     verdict.best_provisional DESC NULLS LAST,
                     proposal_closes_at, control_number
            LIMIT :limit
            """
                .formatted(JdbcProcurementRepository.COLUMNS))
        .param("now", utc(now))
        .param("version", promptVersion)
        .param("limit", limit)
        .query(JdbcProcurementRepository::toProcurement)
        .list();
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }
}
