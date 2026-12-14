package io.github.furlanettoeduardo.radar.api.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.furlanettoeduardo.radar.api.notification.PendingNotifications.Recipient;
import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.notification.DigestCandidate;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Where a company's address lives, and which of its matches it has not been told about yet. */
@Testcontainers
@DisplayName("JDBC notifications")
class JdbcNotificationsIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final Instant NOW = Instant.parse("2026-12-14T11:10:00Z");
  private static final Instant SOON = NOW.plus(Duration.ofDays(3));
  private static final EmailAddress ADDRESS = new EmailAddress("compras@empresa.com.br");

  private static DataSource dataSource;

  private final CompanyId company = new CompanyId(UUID.randomUUID());
  private final SearchProfileId profile = new SearchProfileId(UUID.randomUUID());

  @BeforeAll
  static void migrate() {
    dataSource = MigratedSchema.of(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    jdbc().sql("TRUNCATE TABLE company, procurement, match_notification CASCADE").update();
    Rows.company(jdbc(), company);
    jdbc()
        .sql(
            """
            INSERT INTO search_profile (id, company_id, keywords, cnaes, states, minimum_score)
            VALUES (:id, :company, '{notebook,computador}', '{}', '{}', 50)
            """)
        .param("id", profile.value())
        .param("company", company.value())
        .update();
  }

  private static JdbcClient jdbc() {
    return JdbcClient.create(dataSource);
  }

  private JdbcNotificationSettings settings() {
    return new JdbcNotificationSettings(jdbc());
  }

  private JdbcPendingNotifications pending() {
    return new JdbcPendingNotifications(jdbc());
  }

  private MatchId match(int sequence, String status, Instant closesAt) {
    PncpControlNumber number =
        new PncpControlNumber("12345678000195-1-%06d/2026".formatted(sequence));
    Rows.procurement(jdbc(), number, "Aquisição de notebooks " + sequence, closesAt);
    MatchId id = MatchId.of(number, profile);
    boolean matched = status.equals("MATCHED");
    jdbc()
        .sql(
            """
            INSERT INTO match (id, procurement_control_number, profile_id, status, score,
                               evidence_coverage, ceiling, provisional, reasons, evaluated_at)
            VALUES (:id, :number, :profile, :status, 72, :coverage, :ceiling, false, '[]'::jsonb,
                    :at)
            """)
        .param("id", id.value())
        .param("number", number.value())
        .param("profile", profile.value())
        .param("status", status)
        .param("coverage", matched ? 100 : null)
        .param("ceiling", matched ? null : 90)
        .param("at", NOW.atOffset(ZoneOffset.UTC))
        .update();
    return id;
  }

  // ------------------------------------------------------------------ settings

  @Test
  @DisplayName("a company has no address until it sets one, and can clear it again")
  void setsAndClearsTheAddress() {
    assertThat(settings().addressOf(company)).isEmpty();

    assertThat(settings().setAddress(company, Optional.of(ADDRESS))).isTrue();
    assertThat(settings().addressOf(company)).contains(ADDRESS);

    assertThat(settings().setAddress(company, Optional.empty())).isTrue();
    assertThat(settings().addressOf(company)).isEmpty();
  }

  @Test
  @DisplayName("setting the address of a company that does not exist changes nothing")
  void unknownCompany() {
    assertThat(settings().setAddress(new CompanyId(UUID.randomUUID()), Optional.of(ADDRESS)))
        .isFalse();
  }

  @Test
  @DisplayName("the schema refuses an address another writer did not check")
  void schemaRefusesMalformedAddresses() {
    assertThatThrownBy(
            () ->
                jdbc()
                    .sql("UPDATE company SET notification_email = 'sem arroba' WHERE id = :id")
                    .param("id", company.value())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName(
      "the schema and the domain agree: a local part over 64 characters is refused by both")
  void schemaMatchesTheDomainOnLength() {
    assertThatThrownBy(
            () ->
                jdbc()
                    .sql("UPDATE company SET notification_email = :email WHERE id = :id")
                    .param("email", "a".repeat(65) + "@empresa.com.br")
                    .param("id", company.value())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc()
                    .sql(
                        "UPDATE company SET notification_email = 'a<b@empresa.com.br' WHERE id ="
                            + " :id")
                    .param("id", company.value())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // ------------------------------------------------------------------ pending

  @Test
  @DisplayName("a company whose stored address no longer reads is skipped, not the whole run")
  void unreadableRowsAreSkipped() {
    CompanyId other = new CompanyId(UUID.randomUUID());
    Rows.company(jdbc(), other);
    SearchProfileId otherProfile = new SearchProfileId(UUID.randomUUID());
    jdbc()
        .sql(
            """
            INSERT INTO search_profile (id, company_id, keywords, cnaes, states, minimum_score)
            VALUES (:id, :company, '{}', '{}', '{}', 50)
            """)
        .param("id", otherProfile.value())
        .param("company", other.value())
        .update();
    settings().setAddress(company, Optional.of(ADDRESS));
    match(1, "MATCHED", SOON);
    PncpControlNumber number = new PncpControlNumber("12345678000195-1-000009/2026");
    Rows.procurement(jdbc(), number, "Outro edital", SOON);
    jdbc()
        .sql(
            """
            INSERT INTO match (id, procurement_control_number, profile_id, status, score,
                               evidence_coverage, provisional, reasons, evaluated_at)
            VALUES (:id, :number, :profile, 'MATCHED', 72, 100, false, '[]'::jsonb, :at)
            """)
        .param("id", MatchId.of(number, otherProfile).value())
        .param("number", number.value())
        .param("profile", otherProfile.value())
        .param("at", NOW.atOffset(ZoneOffset.UTC))
        .update();
    // Written by a hand that skipped the check: what the schema once allowed, or an operator's SQL.
    String check =
        jdbc()
            .sql(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint"
                    + " WHERE conname = 'company_notification_email_shape'")
            .query(String.class)
            .single();
    jdbc().sql("ALTER TABLE company DROP CONSTRAINT company_notification_email_shape").update();
    try {
      jdbc()
          .sql("UPDATE company SET notification_email = 'not an address' WHERE id = :id")
          .param("id", other.value())
          .update();

      assertThat(pending().pending(NOW)).extracting(Recipient::company).containsExactly(company);
    } finally {
      jdbc()
          .sql("UPDATE company SET notification_email = NULL WHERE id = :id")
          .param("id", other.value())
          .update();
      jdbc()
          .sql("ALTER TABLE company ADD CONSTRAINT company_notification_email_shape " + check)
          .update();
    }
  }

  @Test
  @DisplayName("a company without an address is never pending")
  void noAddressNoDigest() {
    match(1, "MATCHED", SOON);

    assertThat(pending().pending(NOW)).isEmpty();
  }

  @Test
  @DisplayName("an open match never sent is pending, with what the message needs")
  void openMatchesArePending() {
    settings().setAddress(company, Optional.of(ADDRESS));
    MatchId id = match(1, "MATCHED", SOON);

    List<Recipient> recipients = pending().pending(NOW);

    assertThat(recipients)
        .singleElement()
        .satisfies(
            recipient -> {
              assertThat(recipient.company()).isEqualTo(company);
              assertThat(recipient.address()).isEqualTo(ADDRESS);
              assertThat(recipient.candidates())
                  .singleElement()
                  .satisfies(
                      candidate -> {
                        assertThat(candidate.matchId()).isEqualTo(id);
                        assertThat(candidate.objectDescription())
                            .isEqualTo("Aquisição de notebooks 1");
                        assertThat(candidate.state()).isEqualTo(BrazilianState.SP);
                        assertThat(candidate.estimatedValue()).contains(MonetaryValue.of("50000"));
                        assertThat(candidate.modality()).isEqualTo("Pregao - Eletronico");
                        assertThat(candidate.proposalClosesAt()).isEqualTo(SOON);
                        assertThat(candidate.score()).isEqualTo(Score.of(72));
                        assertThat(candidate.profileKeywords())
                            .containsExactly("notebook", "computador");
                      });
            });
  }

  @Test
  @DisplayName("potential matches and closed notices are not pending")
  void onlyOpenMatches() {
    settings().setAddress(company, Optional.of(ADDRESS));
    match(1, "POTENTIAL", SOON);
    match(2, "MATCHED", NOW);
    MatchId open = match(3, "MATCHED", SOON);

    assertThat(pending().pending(NOW))
        .flatExtracting(Recipient::candidates)
        .extracting(DigestCandidate::matchId)
        .containsExactly(open);
  }

  @Test
  @DisplayName("a recorded match is not pending again, and recording it twice is harmless")
  void recordedMatchesAreNotPending() {
    settings().setAddress(company, Optional.of(ADDRESS));
    MatchId sent = match(1, "MATCHED", SOON);
    MatchId fresh = match(2, "MATCHED", SOON);

    pending().recordSent(company, Set.of(sent), NOW);
    pending().recordSent(company, Set.of(sent), NOW);

    assertThat(pending().pending(NOW))
        .flatExtracting(Recipient::candidates)
        .extracting(DigestCandidate::matchId)
        .containsExactly(fresh);
  }

  @Test
  @DisplayName("a match removed and scored again is still remembered as sent")
  void sentSurvivesRescoring() {
    settings().setAddress(company, Optional.of(ADDRESS));
    MatchId sent = match(1, "MATCHED", SOON);
    pending().recordSent(company, Set.of(sent), NOW);

    jdbc().sql("DELETE FROM match WHERE id = :id").param("id", sent.value()).update();
    match(1, "MATCHED", SOON);

    assertThat(pending().pending(NOW)).isEmpty();
  }
}
