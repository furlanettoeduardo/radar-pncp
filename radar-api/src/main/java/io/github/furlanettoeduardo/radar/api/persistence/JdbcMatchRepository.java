package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.matching.EvidenceCoverage;
import io.github.furlanettoeduardo.radar.domain.matching.Match;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.matching.PotentialMatch;
import io.github.furlanettoeduardo.radar.domain.matching.RuleOutcome;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The PostgreSQL side of {@link MatchRepository}.
 *
 * <p>One table for both kinds, with a status, so that a pair moving from potential to matched and
 * back is one upsert on one primary key rather than a delete in one table and an insert in another
 * that a crash could split.
 *
 * <p>The upsert changes a row only when the verdict changed. An hourly re-score of an unchanged
 * window would otherwise rewrite every kept row every hour, for nothing but WAL and vacuum work,
 * and {@code evaluated_at} would stop meaning when the verdict was reached.
 */
public final class JdbcMatchRepository implements MatchRepository {

  private static final String COLUMNS =
      """
      id, procurement_control_number, profile_id, status, score, evidence_coverage, ceiling,
      reasons::text AS reasons, evaluated_at
      """;

  private static final String UPSERT =
      """
      INSERT INTO match (
        id, procurement_control_number, profile_id, status, score, evidence_coverage, ceiling,
        provisional, reasons, evaluated_at)
      VALUES (:id, :procurement, :profile, :status, :score, :coverage, :ceiling, :provisional,
              CAST(:reasons AS JSONB), :evaluatedAt)
      ON CONFLICT (id) DO UPDATE
        SET status = EXCLUDED.status, score = EXCLUDED.score,
            evidence_coverage = EXCLUDED.evidence_coverage, ceiling = EXCLUDED.ceiling,
            provisional = EXCLUDED.provisional, reasons = EXCLUDED.reasons,
            evaluated_at = EXCLUDED.evaluated_at
        WHERE (match.status, match.score, match.evidence_coverage, match.ceiling, match.reasons)
          IS DISTINCT FROM (EXCLUDED.status, EXCLUDED.score, EXCLUDED.evidence_coverage,
                            EXCLUDED.ceiling, EXCLUDED.reasons)
      """;

  private final JdbcClient jdbc;

  public JdbcMatchRepository(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC repository needs a client");
  }

  @Override
  public void save(Match match) {
    jdbc.sql(UPSERT)
        .param("id", match.id().value())
        .param("procurement", match.procurement().value())
        .param("profile", match.profile().value())
        .param("status", "MATCHED")
        .param("score", match.score().value())
        .param("coverage", match.evidenceCoverage().percent())
        .param("ceiling", null)
        .param("provisional", match.provisional())
        .param("reasons", ReasonsJson.write(match.reasons()))
        .param("evaluatedAt", utc(match.evaluatedAt()))
        .update();
  }

  @Override
  public void savePotential(PotentialMatch potential) {
    jdbc.sql(UPSERT)
        .param("id", potential.id().value())
        .param("procurement", potential.procurement().value())
        .param("profile", potential.profile().value())
        .param("status", "POTENTIAL")
        .param("score", potential.score().value())
        .param("coverage", null)
        .param("ceiling", potential.ceiling().value())
        .param("provisional", isProvisional(potential.reasons()))
        .param("reasons", ReasonsJson.write(potential.reasons()))
        .param("evaluatedAt", utc(potential.evaluatedAt()))
        .update();
  }

  @Override
  public void remove(MatchId id) {
    jdbc.sql("DELETE FROM match WHERE id = :id").param("id", id.value()).update();
  }

  @Override
  public Optional<Match> findById(MatchId id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM match WHERE id = :id AND status = 'MATCHED'")
        .param("id", id.value())
        .query(JdbcMatchRepository::toMatch)
        .optional();
  }

  @Override
  public List<Match> findByProfile(SearchProfileId profile) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM match WHERE profile_id = :profile AND status = 'MATCHED'"
                + " ORDER BY score DESC, procurement_control_number")
        .param("profile", profile.value())
        .query(JdbcMatchRepository::toMatch)
        .list();
  }

  @Override
  public List<PotentialMatch> findPotentialByProfile(SearchProfileId profile) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM match WHERE profile_id = :profile AND status = 'POTENTIAL'"
                + " ORDER BY ceiling DESC, procurement_control_number")
        .param("profile", profile.value())
        .query(JdbcMatchRepository::toPotential)
        .list();
  }

  @Override
  public Set<MatchId> keptIds(SearchProfileId profile) {
    return new HashSet<>(
        jdbc.sql("SELECT id FROM match WHERE profile_id = :profile")
            .param("profile", profile.value())
            .query((row, rowNumber) -> new MatchId(row.getObject("id", UUID.class)))
            .list());
  }

  private static boolean isProvisional(List<MatchReason> reasons) {
    return reasons.stream().anyMatch(reason -> reason.outcome() instanceof RuleOutcome.Pending);
  }

  private static Match toMatch(ResultSet row, int rowNumber) throws SQLException {
    return new Match(
        new MatchId(row.getObject("id", UUID.class)),
        new PncpControlNumber(row.getString("procurement_control_number")),
        new SearchProfileId(row.getObject("profile_id", UUID.class)),
        Score.of(row.getInt("score")),
        EvidenceCoverage.of(row.getInt("evidence_coverage")),
        ReasonsJson.read(row.getString("reasons")),
        row.getObject("evaluated_at", OffsetDateTime.class).toInstant());
  }

  private static PotentialMatch toPotential(ResultSet row, int rowNumber) throws SQLException {
    return new PotentialMatch(
        new MatchId(row.getObject("id", UUID.class)),
        new PncpControlNumber(row.getString("procurement_control_number")),
        new SearchProfileId(row.getObject("profile_id", UUID.class)),
        Score.of(row.getInt("score")),
        Score.of(row.getInt("ceiling")),
        ReasonsJson.read(row.getString("reasons")),
        row.getObject("evaluated_at", OffsetDateTime.class).toInstant());
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }
}
