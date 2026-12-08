package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The read the API serves: a profile's matches with the notice each is about and the user's latest
 * verdict, in one query.
 *
 * <p>A read model rather than the domain: a {@code Match} references its procurement by identity,
 * and assembling a page from the repositories would be a query per row. Only matches, never
 * potential ones, which are not answers yet. Matches of closed notices are history and are left out
 * unless asked for.
 */
public final class MatchViews {

  /** One match as the API shows it. */
  public record MatchView(
      UUID id,
      int score,
      int evidenceCoverage,
      boolean provisional,
      Instant evaluatedAt,
      List<MatchReason> reasons,
      Notice procurement,
      Optional<String> feedback) {}

  /** The notice a match is about. */
  public record Notice(
      String controlNumber,
      String objectDescription,
      String state,
      Optional<BigDecimal> estimatedValue,
      String modality,
      Instant proposalClosesAt) {}

  /** A page of matches, and how many there are in all. */
  public record Page(List<MatchView> matches, int total) {}

  private final JdbcClient jdbc;

  public MatchViews(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a read model needs a client");
  }

  public Page forProfile(
      SearchProfileId profile, boolean includeClosed, Instant now, int limit, int offset) {
    String openOnly = includeClosed ? "" : " AND p.proposal_closes_at > :now";
    int total =
        jdbc.sql(
                """
                SELECT count(*) FROM match m
                JOIN procurement p ON p.control_number = m.procurement_control_number
                WHERE m.profile_id = :profile AND m.status = 'MATCHED'
                """
                    + openOnly)
            .param("profile", profile.value())
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query(Integer.class)
            .single();
    List<MatchView> matches =
        jdbc.sql(
                """
                SELECT m.id, m.score, m.evidence_coverage, m.provisional, m.evaluated_at,
                       m.reasons::text AS reasons, p.control_number, p.object_description,
                       p.state, p.estimated_value, p.modality_name, p.proposal_closes_at,
                       (SELECT f.verdict FROM feedback f WHERE f.match_id = m.id
                        ORDER BY f.given_at DESC, f.id DESC LIMIT 1) AS feedback
                FROM match m
                JOIN procurement p ON p.control_number = m.procurement_control_number
                WHERE m.profile_id = :profile AND m.status = 'MATCHED'
                """
                    + openOnly
                    + " ORDER BY m.score DESC, p.proposal_closes_at, m.id LIMIT :limit OFFSET"
                    + " :offset")
            .param("profile", profile.value())
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("limit", limit)
            .param("offset", offset)
            .query(MatchViews::toView)
            .list();
    return new Page(matches, total);
  }

  private static MatchView toView(ResultSet row, int rowNumber) throws SQLException {
    return new MatchView(
        row.getObject("id", UUID.class),
        row.getInt("score"),
        row.getInt("evidence_coverage"),
        row.getBoolean("provisional"),
        row.getObject("evaluated_at", OffsetDateTime.class).toInstant(),
        ReasonsJson.read(row.getString("reasons")),
        new Notice(
            row.getString("control_number"),
            row.getString("object_description"),
            row.getString("state"),
            Optional.ofNullable(row.getBigDecimal("estimated_value")),
            row.getString("modality_name"),
            row.getObject("proposal_closes_at", OffsetDateTime.class).toInstant()),
        Optional.ofNullable(row.getString("feedback")));
  }
}
