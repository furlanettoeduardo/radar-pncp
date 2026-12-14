package io.github.furlanettoeduardo.radar.api.notification;

import static io.github.furlanettoeduardo.radar.api.notification.Digests.digest;
import static io.github.furlanettoeduardo.radar.api.notification.Digests.entry;
import static io.github.furlanettoeduardo.radar.api.notification.Digests.number;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.DigestEntry;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What the company reads. Brazilian Portuguese, plain text, every time in Brasília: the reader is a
 * Brazilian company and the deadline is the one fact they must not get wrong.
 */
class DigestMessageTest {

  private static final CompanyId COMPANY = new CompanyId(UUID.randomUUID());
  private static final EmailAddress TO = new EmailAddress("compras@empresa.com.br");
  private static final URI CONSOLE = URI.create("https://radar.example.com.br/");
  // 13:00 UTC is 10:00 in Brasília.
  private static final Instant CLOSES = Instant.parse("2026-12-18T13:00:00Z");

  private static DigestMessage render(List<DigestEntry> entries, int omitted) {
    return DigestMessage.of(digest(COMPANY, TO, entries, omitted), CONSOLE);
  }

  @Test
  @DisplayName("the subject counts the notices, singular and plural, the unlisted ones included")
  void subjectCountsNotices() {
    DigestEntry one = entry(number(1), Optional.empty(), CLOSES);
    DigestEntry two = entry(number(2), Optional.empty(), CLOSES);

    assertThat(render(List.of(one), 0).subject()).isEqualTo("Radar PNCP: 1 nova oportunidade");
    assertThat(render(List.of(one, two), 3).subject())
        .isEqualTo("Radar PNCP: 5 novas oportunidades");
  }

  @Test
  @DisplayName("each notice says what, how good a fit, where, how much, until when, and a link")
  void eachNoticeIsComplete() {
    String body =
        render(List.of(entry(number(343), Optional.of(MonetaryValue.of("50000")), CLOSES)), 0)
            .body();

    assertThat(body)
        .contains("1. Aquisição de notebooks para a Secretaria de Educação")
        .contains("Nota 82")
        .contains("Pregão - Eletrônico")
        .contains("SP")
        .containsPattern("R\\$\\s50\\.000,00")
        .contains("Propostas até 18/12/2026 às 10:00 (horário de Brasília)")
        .contains("Perfil: notebook, computador")
        .contains("https://pncp.gov.br/app/editais/12345678000195/2026/343");
  }

  @Test
  @DisplayName("a confidential budget is said to be confidential, not zero")
  void confidentialBudget() {
    assertThat(render(List.of(entry(number(1), Optional.empty(), CLOSES)), 0).body())
        .contains("Valor sigiloso");
  }

  @Test
  @DisplayName("a control number of another shape gets no link rather than a broken one")
  void noLinkForAnotherShape() {
    String body =
        render(List.of(entry(new PncpControlNumber("outro-formato"), Optional.empty(), CLOSES)), 0)
            .body();

    assertThat(body).doesNotContain("pncp.gov.br/app/editais");
  }

  @Test
  @DisplayName("the unlisted notices are pointed to the console, which is also linked")
  void pointsToTheConsole() {
    String body = render(List.of(entry(number(1), Optional.empty(), CLOSES)), 4).body();

    assertThat(body).contains("E mais 4 no console.").contains("https://radar.example.com.br/");
  }

  @Test
  @DisplayName("the message says why it was sent and how to stop it")
  void saysHowToStop() {
    assertThat(render(List.of(entry(number(1), Optional.empty(), CLOSES)), 0).body())
        .contains("Notificações");
  }

  @Test
  @DisplayName("a very long object is cut, so one notice cannot fill the message")
  void longObjectsAreCut() {
    DigestEntry longOne =
        new DigestEntry(
            number(1),
            "x".repeat(1000),
            io.github.furlanettoeduardo.radar.domain.common.BrazilianState.SP,
            Optional.empty(),
            "Dispensa",
            CLOSES,
            io.github.furlanettoeduardo.radar.domain.common.Score.of(70),
            List.of());

    String body = render(List.of(longOne), 0).body();

    assertThat(body).doesNotContain("x".repeat(301)).contains("x".repeat(280) + "…");
  }
}
