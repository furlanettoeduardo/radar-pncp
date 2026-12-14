package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.api.notification.PendingNotifications;
import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.notification.DigestCandidate;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The PostgreSQL side of {@link PendingNotifications}: one query for every company's unsent open
 * matches, and an insert per match sent.
 */
public final class JdbcPendingNotifications implements PendingNotifications {

  private static final Logger LOG = LoggerFactory.getLogger(JdbcPendingNotifications.class);

  private final JdbcClient jdbc;

  public JdbcPendingNotifications(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC adapter needs a client");
  }

  private record Row(CompanyId company, EmailAddress address, DigestCandidate candidate) {}

  @Override
  public List<Recipient> pending(Instant now) {
    List<Row> rows =
        jdbc
            .sql(
                """
                SELECT c.id AS company_id, c.notification_email, m.id AS match_id, m.score,
                       p.control_number, left(p.object_description, 300) AS object_description,
                       p.state, p.estimated_value,
                       p.modality_name, p.proposal_closes_at, sp.keywords
                FROM match m
                JOIN search_profile sp ON sp.id = m.profile_id
                JOIN company c ON c.id = sp.company_id
                JOIN procurement p ON p.control_number = m.procurement_control_number
                WHERE m.status = 'MATCHED'
                  AND c.notification_email IS NOT NULL
                  AND p.proposal_closes_at > :now
                  AND NOT EXISTS (
                    SELECT 1 FROM match_notification n WHERE n.match_id = m.id)
                ORDER BY c.id, m.id
                """)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query(JdbcPendingNotifications::toRow)
            .list()
            .stream()
            .flatMap(Optional::stream)
            .toList();
    Map<CompanyId, List<Row>> byCompany = new LinkedHashMap<>();
    rows.forEach(row -> byCompany.computeIfAbsent(row.company(), id -> new ArrayList<>()).add(row));
    return byCompany.values().stream()
        .map(
            group ->
                new Recipient(
                    group.getFirst().company(),
                    group.getFirst().address(),
                    group.stream().map(Row::candidate).toList()))
        .toList();
  }

  @Override
  public void recordSent(CompanyId company, Set<MatchId> matches, Instant at) {
    for (MatchId match : matches) {
      jdbc.sql(
              """
              INSERT INTO match_notification (match_id, company_id, notified_at)
              VALUES (:match, :company, :at)
              ON CONFLICT (match_id) DO NOTHING
              """)
          .param("match", match.value())
          .param("company", company.value())
          .param("at", at.atOffset(ZoneOffset.UTC))
          .update();
    }
  }

  /**
   * A row the domain refuses, an address another writer stored, is skipped and logged rather than
   * failing the query: one company's bad row must not keep every other company's digest.
   */
  private static Optional<Row> toRow(ResultSet row, int rowNumber) throws SQLException {
    try {
      return Optional.of(read(row));
    } catch (IllegalArgumentException | NullPointerException unreadable) {
      LOG.warn(
          "notifications skipped match {} of company {}: {}",
          row.getString("match_id"),
          row.getString("company_id"),
          unreadable.toString());
      return Optional.empty();
    }
  }

  private static Row read(ResultSet row) throws SQLException {
    java.sql.Array array = row.getArray("keywords");
    String[] keywords = array == null ? new String[0] : (String[]) array.getArray();
    return new Row(
        new CompanyId(row.getObject("company_id", UUID.class)),
        new EmailAddress(row.getString("notification_email")),
        new DigestCandidate(
            new MatchId(row.getObject("match_id", UUID.class)),
            new PncpControlNumber(row.getString("control_number")),
            row.getString("object_description"),
            BrazilianState.valueOf(row.getString("state")),
            Optional.ofNullable(row.getBigDecimal("estimated_value")).map(MonetaryValue::new),
            row.getString("modality_name"),
            row.getObject("proposal_closes_at", OffsetDateTime.class).toInstant(),
            Score.of(row.getInt("score")),
            List.of(keywords)));
  }
}
