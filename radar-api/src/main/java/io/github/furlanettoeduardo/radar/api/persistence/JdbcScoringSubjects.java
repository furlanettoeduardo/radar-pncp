package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.api.matching.ScoringSubjects;
import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.Enrichment;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.matching.ScoringSubject;
import io.github.furlanettoeduardo.radar.domain.procurement.Modality;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Open procurements with their classification, in one query.
 *
 * <p>The classification is joined by the hash of the notice text, the same SHA-256 over UTF-8 that
 * {@link EnrichmentKey} computes and the enrichment job keys the cache on (ADR 0007, ADR 0015). The
 * newest prompt version a text was classified under wins: this service does not know which version
 * the enrichment job is asking today, and an answer to the newest question is the best there is.
 *
 * <p>The procurement mapping repeats radar-ingestion's. The two services share the schema, not
 * code, and both mappings are held to that schema by integration tests that apply the real
 * migrations.
 */
public final class JdbcScoringSubjects implements ScoringSubjects {

  private final JdbcClient jdbc;

  public JdbcScoringSubjects(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC reader needs a client");
  }

  @Override
  public List<ScoringSubject> open(Instant now) {
    return jdbc.sql(
            """
            SELECT p.control_number, p.object_description, p.state, p.estimated_value,
                   p.modality_code, p.modality_name, p.published_at, p.proposal_opens_at,
                   p.proposal_closes_at, p.source_payload_hash, p.source_updated_at,
                   e.text_hash, e.prompt_version, e.segment, e.confidence, e.model,
                   e.generated_at
            FROM procurement p
            LEFT JOIN LATERAL (
              SELECT * FROM enrichment
              -- Cast to the column's type, so the comparison can use the primary key: a CHAR
              -- column compared with TEXT is cast to TEXT instead, and the index is not used.
              WHERE text_hash
                    = CAST(encode(sha256(convert_to(p.object_description, 'UTF8')), 'hex')
                           AS CHAR(64))
              ORDER BY prompt_version DESC
              LIMIT 1
            ) e ON TRUE
            WHERE p.proposal_closes_at > :now
            ORDER BY p.proposal_closes_at, p.control_number
            """)
        .param("now", now.atOffset(ZoneOffset.UTC))
        .query(JdbcScoringSubjects::toSubject)
        .list();
  }

  private static ScoringSubject toSubject(ResultSet row, int rowNumber) throws SQLException {
    Procurement procurement =
        new Procurement(
            new PncpControlNumber(row.getString("control_number")),
            row.getString("object_description"),
            BrazilianState.valueOf(row.getString("state")),
            Optional.ofNullable(row.getBigDecimal("estimated_value")).map(MonetaryValue::new),
            Modality.of(row.getInt("modality_code"), row.getString("modality_name")),
            instantAt(row, "published_at"),
            instantAt(row, "proposal_opens_at"),
            instantAt(row, "proposal_closes_at"),
            row.getString("source_payload_hash"),
            Optional.ofNullable(row.getObject("source_updated_at", OffsetDateTime.class))
                .map(OffsetDateTime::toInstant));
    String hash = row.getString("text_hash");
    if (hash == null) {
      return ScoringSubject.unenriched(procurement);
    }
    return ScoringSubject.enriched(
        procurement,
        Enrichment.of(
            procurement.controlNumber(),
            new EnrichmentKey(hash.strip(), row.getInt("prompt_version")),
            new Classification(
                ProcurementSegment.valueOf(row.getString("segment")),
                Confidence.of(row.getDouble("confidence")),
                row.getString("model"),
                instantAt(row, "generated_at"))));
  }

  private static Instant instantAt(ResultSet row, String column) throws SQLException {
    return row.getObject(column, OffsetDateTime.class).toInstant();
  }
}
