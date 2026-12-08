package io.github.furlanettoeduardo.radar.api.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** What V7 refuses on its own, whoever is writing: a backstop to the domain, not a replacement. */
@Testcontainers
@DisplayName("profiles and matches schema")
class ProfilesAndMatchesSchemaIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource = MigratedSchema.of(POSTGRES);
  }

  private static JdbcClient jdbc() {
    return JdbcClient.create(dataSource);
  }

  private static UUID aCompany() {
    UUID id = UUID.randomUUID();
    jdbc()
        .sql("INSERT INTO company (id, cnpj, primary_cnae, state) VALUES (:id, :cnpj, '62', 'SP')")
        .param("id", id)
        .param(
            "cnpj",
            "%012d00".formatted(Math.abs(id.getLeastSignificantBits()) % 1_000_000_000_000L))
        .update();
    return id;
  }

  private static void profile(String states, String minimum, String maximum, int score) {
    jdbc()
        .sql(
            """
            INSERT INTO search_profile (
              id, company_id, keywords, cnaes, states, value_minimum, value_maximum, minimum_score)
            VALUES (:id, :company, '{}', '{}', CAST(:states AS TEXT[]),
                    CAST(:minimum AS NUMERIC), CAST(:maximum AS NUMERIC), :score)
            """)
        .param("id", UUID.randomUUID())
        .param("company", aCompany())
        .param("states", states)
        .param("minimum", minimum)
        .param("maximum", maximum)
        .param("score", score)
        .update();
  }

  @Test
  @DisplayName("a CNPJ outside the alphanumeric shape is refused")
  void aMalformedCnpjIsRefused() {
    assertThatThrownBy(
            () ->
                jdbc()
                    .sql(
                        "INSERT INTO company (id, cnpj, primary_cnae, state)"
                            + " VALUES (:id, 'ab.cd', '62', 'SP')")
                    .param("id", UUID.randomUUID())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a profile naming a state the domain does not know is refused")
  void anUnknownStateIsRefused() {
    assertThatThrownBy(() -> profile("{SP,XX}", null, null, 50))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("half a value range, or one upside down, is refused")
  void aBrokenValueRangeIsRefused() {
    assertThatThrownBy(() -> profile("{SP}", "100", null, 50))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> profile("{SP}", "100", "10", 50))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a keyword or CNAE list with a missing element is refused")
  void aListWithAHoleIsRefused() {
    assertThatThrownBy(
            () ->
                jdbc()
                    .sql(
                        """
                        INSERT INTO search_profile (
                          id, company_id, keywords, cnaes, states, minimum_score)
                        VALUES (:id, :company, ARRAY['notebook', NULL], '{}', '{}', 50)
                        """)
                    .param("id", UUID.randomUUID())
                    .param("company", aCompany())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a threshold outside 0 to 100 is refused")
  void aThresholdOutOfRangeIsRefused() {
    assertThatThrownBy(() -> profile("{SP}", null, null, 101))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("a potential match without a ceiling, or a match with one, is refused")
  void theFieldsFollowTheStatus() {
    UUID profile = UUID.randomUUID();
    jdbc()
        .sql(
            """
            INSERT INTO search_profile (id, company_id, keywords, cnaes, states, minimum_score)
            VALUES (:id, :company, '{}', '{}', '{}', 50)
            """)
        .param("id", profile)
        .param("company", aCompany())
        .update();
    Rows.procurement(
        jdbc(),
        new io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber(
            "44935278000126-1-000001/2026"),
        "Aquisicao de notebooks",
        java.time.Instant.parse("2027-01-01T00:00:00Z"));

    assertThatThrownBy(() -> match(profile, "POTENTIAL", null, null))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> match(profile, "MATCHED", 70, 90))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> match(profile, "SHOWN", 70, null))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static void match(UUID profile, String status, Integer coverage, Integer ceiling) {
    jdbc()
        .sql(
            """
            INSERT INTO match (id, procurement_control_number, profile_id, status, score,
                               evidence_coverage, ceiling, provisional, reasons, evaluated_at)
            VALUES (:id, '44935278000126-1-000001/2026', :profile, :status, 60, :coverage,
                    :ceiling, FALSE, '[]', :at)
            """)
        .param("id", UUID.randomUUID())
        .param("profile", profile)
        .param("status", status)
        .param("coverage", coverage)
        .param("ceiling", ceiling)
        .param("at", OffsetDateTime.of(2026, 12, 8, 12, 0, 0, 0, ZoneOffset.UTC))
        .update();
  }
}
