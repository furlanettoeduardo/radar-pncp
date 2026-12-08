package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.feedback.Feedback;
import io.github.furlanettoeduardo.radar.domain.feedback.FeedbackId;
import io.github.furlanettoeduardo.radar.domain.feedback.Verdict;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.port.FeedbackRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The PostgreSQL side of {@link FeedbackRepository}. Append only, as the port says. */
public final class JdbcFeedbackRepository implements FeedbackRepository {

  private final JdbcClient jdbc;

  public JdbcFeedbackRepository(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC repository needs a client");
  }

  @Override
  public void record(Feedback feedback) {
    jdbc.sql(
            """
            INSERT INTO feedback (id, match_id, verdict, given_at)
            VALUES (:id, :match, :verdict, :givenAt)
            """)
        .param("id", feedback.id().value())
        .param("match", feedback.match().value())
        .param("verdict", feedback.verdict().name())
        .param("givenAt", feedback.givenAt().atOffset(ZoneOffset.UTC))
        .update();
  }

  @Override
  public List<Feedback> findByMatch(MatchId match) {
    return jdbc.sql(
            """
            SELECT id, match_id, verdict, given_at FROM feedback
            WHERE match_id = :match ORDER BY given_at, id
            """)
        .param("match", match.value())
        .query(
            (row, rowNumber) ->
                new Feedback(
                    new FeedbackId(row.getObject("id", UUID.class)),
                    new MatchId(row.getObject("match_id", UUID.class)),
                    Verdict.valueOf(row.getString("verdict")),
                    row.getObject("given_at", OffsetDateTime.class).toInstant()))
        .list();
  }
}
