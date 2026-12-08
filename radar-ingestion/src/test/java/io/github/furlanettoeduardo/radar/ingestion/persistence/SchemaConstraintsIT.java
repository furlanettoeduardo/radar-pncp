package io.github.furlanettoeduardo.radar.ingestion.persistence;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * What the schema refuses on its own, whoever is writing.
 *
 * <p>The adapters only ever write a {@link BrazilianState} by name, so they cannot produce a bad
 * state. The backfill can: it is hand-run SQL with bound values, and a typo there used to insert
 * fine and then break {@code pending()} for every cycle that followed, since a manual chunk stays
 * pending until it succeeds. One lowercase {@code sp} stopped all discovery. The schema is the only
 * place that sees every writer.
 *
 * <p>Every enum value is checked to be accepted as well as junk to be refused, so that the CHECK
 * list and the enum cannot drift apart in either direction without this failing.
 */
@Testcontainers
@DisplayName("schema constraints")
class SchemaConstraintsIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final OffsetDateTime NOW =
      OffsetDateTime.of(2026, 9, 24, 12, 0, 0, 0, ZoneOffset.UTC);

  private static DataSource dataSource;

  @BeforeAll
  static void applyTheRealMigrations() {
    dataSource = SchemaFixture.migrated(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    jdbc()
        .sql(
            """
            TRUNCATE TABLE discovery_chunk, discovery_coverage_gap, procurement,
              enrichment, enrichment_decline, enrichment_failure, enrichment_call CASCADE
            """)
        .update();
  }

  private static final String HASH =
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

  private static void insertEnrichment(
      String hash, int version, String segment, double confidence) {
    jdbc()
        .sql(
            """
            INSERT INTO enrichment (
              text_hash, prompt_version, segment, confidence, model, generated_at)
            VALUES (:hash, :version, :segment, :confidence, 'openai/gpt-oss-20b', :now)
            """)
        .param("hash", hash)
        .param("version", version)
        .param("segment", segment)
        .param("confidence", confidence)
        .param("now", NOW)
        .update();
  }

  @ParameterizedTest
  @EnumSource(ProcurementSegment.class)
  @DisplayName("every segment the domain knows can be kept as a classification")
  void everyKnownSegmentIsAccepted(ProcurementSegment segment) {
    assertThatCode(() -> insertEnrichment(HASH, 1, segment.name(), 0.5)).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {"it_services", "CONSTRUCTION", ""})
  @DisplayName("a segment outside the closed vocabulary is refused")
  void anUnknownSegmentIsRefused(String segment) {
    assertThatThrownBy(() -> insertEnrichment(HASH, 1, segment, 0.5))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(doubles = {-0.01, 1.01, Double.NaN})
  @DisplayName("a confidence outside [0,1] is refused, NaN included")
  void aConfidenceOutsideTheRangeIsRefused(double confidence) {
    assertThatThrownBy(() -> insertEnrichment(HASH, 1, "IT_SERVICES", confidence))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "not-a-hash",
        "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015a"
      })
  @DisplayName("a key that is not a lower case SHA-256 is refused")
  void aKeyThatIsNotASha256IsRefused(String hash) {
    assertThatThrownBy(() -> insertEnrichment(hash, 1, "IT_SERVICES", 0.5))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a prompt version starts at one")
  void aPromptVersionStartsAtOne() {
    assertThatThrownBy(() -> insertEnrichment(HASH, 0, "IT_SERVICES", 0.5))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a decline must say why")
  void aDeclineMustSayWhy() {
    assertThatThrownBy(
            () ->
                jdbc()
                    .sql(
                        """
                        INSERT INTO enrichment_decline (
                          text_hash, prompt_version, reason, declined_at)
                        VALUES (:hash, 1, ' ', :now)
                        """)
                    .param("hash", HASH)
                    .param("now", NOW)
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static JdbcClient jdbc() {
    return JdbcClient.create(dataSource);
  }

  private static void insertChunk(String state, int modality) {
    jdbc()
        .sql(
            """
            INSERT INTO discovery_chunk (
              cycle_date, publication_date, modality_code, state, origin, planned_at, attempts)
            VALUES (:cycle, :publication, :modality, :state, 'MANUAL', :now, 0)
            """)
        .param("cycle", LocalDate.of(2026, 9, 24))
        .param("publication", LocalDate.of(2026, 9, 23))
        .param("modality", modality)
        .param("state", state)
        .param("now", NOW)
        .update();
  }

  private static void insertGap(String state, OffsetDateTime resolvedAt) {
    jdbc()
        .sql(
            """
            INSERT INTO discovery_coverage_gap (
              publication_date, modality_code, state, detected_at, resolved_at)
            VALUES (:publication, 6, :state, :now, :resolved)
            """)
        .param("publication", LocalDate.of(2026, 9, 20))
        .param("state", state)
        .param("now", NOW)
        .param("resolved", resolvedAt)
        .update();
  }

  private static void insertProcurement(String state) {
    jdbc()
        .sql(
            """
            INSERT INTO procurement (
              control_number, object_description, state, modality_code, modality_name,
              published_at, proposal_opens_at, proposal_closes_at, source_payload_hash)
            VALUES (:control, 'Aquisicao de computadores', :state, 6, 'Pregao - Eletronico',
                    :now, :now, :now, 'hash')
            """)
        .param("control", "44935278000126-1-000343/2025-" + state)
        .param("state", state)
        .param("now", NOW)
        .update();
  }

  @ParameterizedTest
  @EnumSource(BrazilianState.class)
  @DisplayName("every state the domain knows is accepted by every table that stores one")
  void everyKnownStateIsAccepted(BrazilianState state) {
    assertThatCode(
            () -> {
              insertChunk(state.name(), 6);
              insertGap(state.name(), null);
              insertProcurement(state.name());
            })
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {"sp", "XX", "S"})
  @DisplayName("a state the domain does not know is refused by every table that stores one")
  void anUnknownStateIsRefused(String state) {
    assertThatThrownBy(() -> insertChunk(state, 6))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> insertGap(state, null))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> insertProcurement(state))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -6})
  @DisplayName("a chunk's modality code is positive, as the procurement table already requires")
  void aChunkModalityIsPositive(int modality) {
    assertThatThrownBy(() -> insertChunk("SP", modality))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a completed chunk cannot report a negative count of pages or notices")
  void completionCountsAreNotNegative() {
    insertChunk("SP", 6);

    assertThatThrownBy(
            () ->
                jdbc()
                    .sql(
                        """
                        UPDATE discovery_chunk
                        SET completed_at = :now, pages_fetched = -1, notices_published = 0
                        """)
                    .param("now", NOW)
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a gap cannot be resolved before it was detected")
  void aGapIsResolvedAfterItWasDetected() {
    assertThatThrownBy(() -> insertGap("SP", NOW.minusHours(1)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
