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
                + " procurement, company CASCADE")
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
        ProcurementSegment.IT_HARDWARE, Confidence.of(0.9), "openai/gpt-oss-20b", NOW);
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

  @Test
  @DisplayName(
      "a potential match goes first, then a provisional match, then the rest (ADR 0006, 0017)")
  void aProcurementAProfileCouldMatchGoesFirst() {
    stored("44935278000126-1-000001/2026", "Aquisicao de cadeiras", NOW.plus(2, ChronoUnit.DAYS));
    stored("44935278000126-1-000002/2026", "Aquisicao de notebooks", NOW.plus(9, ChronoUnit.DAYS));
    stored("44935278000126-1-000003/2026", "Aquisicao de tablets", NOW.plus(5, ChronoUnit.DAYS));
    scored("44935278000126-1-000002/2026", "POTENTIAL", 45);
    scored("44935278000126-1-000003/2026", "MATCHED", 60);

    assertThat(adapter().pending(NOW, 1, 10))
        .extracting(Procurement::objectDescription)
        .as("only a potential match can flip on a classification, so it goes first")
        .containsExactly("Aquisicao de notebooks", "Aquisicao de tablets", "Aquisicao de cadeiras");
  }

  /** A profile's verdict on a procurement, as radar-api's matching job writes it. */
  private static void scored(String controlNumber, String status, int score) {
    java.util.UUID company = java.util.UUID.randomUUID();
    java.util.UUID profile = java.util.UUID.randomUUID();
    jdbc()
        .sql(
            "INSERT INTO company (id, cnpj, primary_cnae, state) VALUES (:id, :cnpj, '6201', 'SP')")
        .param("id", company)
        .param(
            "cnpj",
            "%012d00".formatted(Math.abs(company.getMostSignificantBits()) % 1_000_000_000_000L))
        .update();
    jdbc()
        .sql(
            """
            INSERT INTO search_profile (id, company_id, keywords, cnaes, states, minimum_score)
            VALUES (:id, :company, '{}', '{}', '{}', 50)
            """)
        .param("id", profile)
        .param("company", company)
        .update();
    jdbc()
        .sql(
            """
            INSERT INTO match (id, procurement_control_number, profile_id, status, score,
                               evidence_coverage, ceiling, provisional, reasons, evaluated_at)
            VALUES (:id, :procurement, :profile, :status, :score,
                    CASE WHEN :status = 'MATCHED' THEN 70 END,
                    CASE WHEN :status = 'POTENTIAL' THEN 75 END,
                    TRUE, '[]', :at)
            """)
        .param("id", java.util.UUID.randomUUID())
        .param("procurement", controlNumber)
        .param("profile", profile)
        .param("status", status)
        .param("score", score)
        .param("at", NOW.atOffset(java.time.ZoneOffset.UTC))
        .update();
  }
}
