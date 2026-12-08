package io.github.furlanettoeduardo.radar.api.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.matching.ScoringSubject;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The read scoring needs: open procurements, each with its classification if it has one. */
@Testcontainers
@DisplayName("JDBC scoring subjects")
class JdbcScoringSubjectsIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final PncpControlNumber OPEN =
      new PncpControlNumber("44935278000126-1-000001/2026");
  private static final PncpControlNumber CLOSED =
      new PncpControlNumber("44935278000126-1-000002/2026");
  private static final String TEXT = "Aquisição de notebooks";

  private static DataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource = MigratedSchema.of(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    jdbc().sql("TRUNCATE TABLE procurement, enrichment CASCADE").update();
  }

  private static JdbcClient jdbc() {
    return JdbcClient.create(dataSource);
  }

  private static void classified(String text, int version, ProcurementSegment segment) {
    jdbc()
        .sql(
            """
            INSERT INTO enrichment (text_hash, prompt_version, segment, confidence, model,
                                    generated_at)
            VALUES (:hash, :version, :segment, 0.9, 'openai/gpt-oss-20b', :at)
            """)
        .param("hash", EnrichmentKey.of(text, version).textHash())
        .param("version", version)
        .param("segment", segment.name())
        .param("at", NOW.atOffset(ZoneOffset.UTC))
        .update();
  }

  private List<ScoringSubject> open() {
    return new JdbcScoringSubjects(jdbc()).open(NOW);
  }

  @Test
  @DisplayName("only procurements still open are scored")
  void onlyOpenProcurements() {
    Rows.procurement(jdbc(), OPEN, TEXT, NOW.plus(5, ChronoUnit.DAYS));
    Rows.procurement(jdbc(), CLOSED, TEXT, NOW);

    assertThat(open())
        .extracting(subject -> subject.procurement().controlNumber())
        .containsExactly(OPEN);
  }

  @Test
  @DisplayName("an unclassified procurement is scored without enrichment, which is not an error")
  void anUnclassifiedProcurementHasNoEnrichment() {
    Rows.procurement(jdbc(), OPEN, TEXT, NOW.plus(5, ChronoUnit.DAYS));

    assertThat(open().getFirst().enrichment()).isEmpty();
  }

  @Test
  @DisplayName("a classified text brings its classification, under the newest prompt")
  void theNewestClassificationIsUsed() {
    Rows.procurement(jdbc(), OPEN, TEXT, NOW.plus(5, ChronoUnit.DAYS));
    classified(TEXT, 1, ProcurementSegment.OFFICE_SUPPLIES);
    classified(TEXT, 2, ProcurementSegment.IT_HARDWARE);

    ScoringSubject subject = open().getFirst();

    assertThat(subject.enrichment())
        .hasValueSatisfying(
            enrichment -> {
              assertThat(enrichment.segment()).isEqualTo(ProcurementSegment.IT_HARDWARE);
              assertThat(enrichment.procurement()).isEqualTo(OPEN);
            });
  }
}
