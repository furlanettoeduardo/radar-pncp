package io.github.furlanettoeduardo.radar.ingestion.persistence;

import static io.github.furlanettoeduardo.radar.domain.ProcurementBuilder.aProcurement;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentRepository;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentRepositoryContract;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The JDBC enrichment cache, held to the domain's contract, and the query that picks what still
 * needs a model call.
 */
@Testcontainers
@DisplayName("JDBC EnrichmentRepository")
class JdbcEnrichmentRepositoryIT extends EnrichmentRepositoryContract {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final String TEXT = "Aquisição de notebooks para as escolas municipais";

  private static DataSource dataSource;

  @BeforeAll
  static void applyTheRealMigrations() {
    dataSource = SchemaFixture.migrated(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    jdbc()
        .sql(
            "TRUNCATE TABLE enrichment, enrichment_decline, enrichment_failure, enrichment_call,"
                + " procurement")
        .update();
  }

  private static JdbcClient jdbc() {
    return JdbcClient.create(dataSource);
  }

  @Override
  protected EnrichmentRepository repository() {
    return new JdbcEnrichmentRepository(jdbc());
  }

  private JdbcEnrichmentRepository adapter() {
    return new JdbcEnrichmentRepository(jdbc());
  }

  private static Procurement stored(String controlNumber, String text, Instant closesAt) {
    Procurement procurement =
        aProcurement()
            .identifiedBy(controlNumber)
            .describing(text)
            .openingAt(closesAt.minus(10, ChronoUnit.DAYS))
            .closingAt(closesAt)
            .build();
    new JdbcProcurementRepository(jdbc()).insertIfAbsent(procurement);
    return procurement;
  }

  private static Classification classified() {
    return new Classification(
        ProcurementSegment.IT_HARDWARE, Confidence.of(0.9), "claude-opus-5-5", NOW);
  }

  @Test
  @DisplayName("PostgreSQL computes the same text hash as the domain, accents included")
  void postgresHashesTheTextAsTheDomainDoes() {
    String inSql =
        jdbc()
            .sql("SELECT encode(sha256(convert_to(:text, 'UTF8')), 'hex')")
            .param("text", TEXT)
            .query(String.class)
            .single();

    assertThat(inSql).isEqualTo(EnrichmentKey.of(TEXT, 1).textHash());
  }

  @Test
  @DisplayName("an open procurement nobody classified is pending")
  void anOpenUnclassifiedProcurementIsPending() {
    stored("44935278000126-1-000001/2026", TEXT, NOW.plus(5, ChronoUnit.DAYS));

    assertThat(adapter().pending(NOW, 1, 10))
        .extracting(Procurement::controlNumber)
        .containsExactly(new PncpControlNumber("44935278000126-1-000001/2026"));
  }

  @Test
  @DisplayName("a procurement whose window has closed is not worth a call")
  void aClosedProcurementIsNotPending() {
    stored("44935278000126-1-000001/2026", TEXT, NOW);

    assertThat(adapter().pending(NOW, 1, 10)).isEmpty();
  }

  @Test
  @DisplayName("a text classified under the current prompt is not pending")
  void aClassifiedTextIsNotPending() {
    stored("44935278000126-1-000001/2026", TEXT, NOW.plus(5, ChronoUnit.DAYS));
    adapter().save(EnrichmentKey.of(TEXT, 1), classified());

    assertThat(adapter().pending(NOW, 1, 10)).isEmpty();
  }

  @Test
  @DisplayName("a text classified under an older prompt is pending again")
  void aTextClassifiedUnderAnOlderPromptIsPending() {
    stored("44935278000126-1-000001/2026", TEXT, NOW.plus(5, ChronoUnit.DAYS));
    adapter().save(EnrichmentKey.of(TEXT, 1), classified());

    assertThat(adapter().pending(NOW, 2, 10)).hasSize(1);
  }

  @Test
  @DisplayName("a declined text is not pending")
  void aDeclinedTextIsNotPending() {
    stored("44935278000126-1-000001/2026", TEXT, NOW.plus(5, ChronoUnit.DAYS));
    adapter().recordDecline(EnrichmentKey.of(TEXT, 1), "refused", NOW);

    assertThat(adapter().pending(NOW, 1, 10)).isEmpty();
  }

  @Test
  @DisplayName("two procurements with one text are one question")
  void oneTextIsAskedOnce() {
    stored("44935278000126-1-000001/2026", TEXT, NOW.plus(5, ChronoUnit.DAYS));
    stored("44935278000126-1-000002/2026", TEXT, NOW.plus(6, ChronoUnit.DAYS));

    assertThat(adapter().pending(NOW, 1, 10)).hasSize(1);
  }

  @Test
  @DisplayName("the soonest to close goes first, and no more than asked for")
  void theSoonestToCloseGoesFirst() {
    stored("44935278000126-1-000001/2026", "Aquisicao de cadeiras", NOW.plus(9, ChronoUnit.DAYS));
    stored("44935278000126-1-000002/2026", "Aquisicao de mesas", NOW.plus(2, ChronoUnit.DAYS));
    stored("44935278000126-1-000003/2026", "Aquisicao de armarios", NOW.plus(5, ChronoUnit.DAYS));

    assertThat(adapter().pending(NOW, 1, 2))
        .extracting(Procurement::objectDescription)
        .containsExactly("Aquisicao de mesas", "Aquisicao de armarios");
  }
}
