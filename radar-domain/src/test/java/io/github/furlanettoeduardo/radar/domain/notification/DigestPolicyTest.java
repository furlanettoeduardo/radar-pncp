package io.github.furlanettoeduardo.radar.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What goes into one company's message. One message per company and run, never one per match: a
 * company with three profiles and twenty new matches gets one email, not twenty.
 */
class DigestPolicyTest {

  private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");
  private static final CompanyId COMPANY = new CompanyId(UUID.randomUUID());
  private static final EmailAddress TO = new EmailAddress("compras@empresa.com.br");
  private static final SearchProfileId PROFILE_A = new SearchProfileId(UUID.randomUUID());
  private static final SearchProfileId PROFILE_B = new SearchProfileId(UUID.randomUUID());

  private final DigestPolicy policy = new DigestPolicy(3);

  @Test
  @DisplayName("nothing new means no message at all")
  void nothingNewMeansNoMessage() {
    assertThat(policy.compose(COMPANY, TO, List.of(), NOW)).isEmpty();
  }

  @Test
  @DisplayName("a notice whose proposal window has closed is not news")
  void closedNoticesAreLeftOut() {
    DigestCandidate closed = candidate("1", PROFILE_A, 90, NOW);
    DigestCandidate open = candidate("2", PROFILE_A, 60, NOW.plusSeconds(1));

    Digest digest = policy.compose(COMPANY, TO, List.of(closed, open), NOW).orElseThrow();

    assertThat(digest.entries()).extracting(DigestEntry::procurement).containsExactly(number("2"));
    assertThat(digest.covered()).containsExactly(open.matchId());
  }

  @Test
  @DisplayName("only closed notices means no message")
  void onlyClosedMeansNoMessage() {
    assertThat(policy.compose(COMPANY, TO, List.of(candidate("1", PROFILE_A, 90, NOW)), NOW))
        .isEmpty();
  }

  @Test
  @DisplayName("best score first, then the deadline that comes soonest")
  void bestFirstThenSoonest() {
    DigestCandidate late = candidate("1", PROFILE_A, 70, NOW.plus(Duration.ofDays(9)));
    DigestCandidate soon = candidate("2", PROFILE_A, 70, NOW.plus(Duration.ofDays(2)));
    DigestCandidate best = candidate("3", PROFILE_A, 95, NOW.plus(Duration.ofDays(5)));

    Digest digest = policy.compose(COMPANY, TO, List.of(late, soon, best), NOW).orElseThrow();

    assertThat(digest.entries())
        .extracting(DigestEntry::procurement)
        .containsExactly(number("3"), number("2"), number("1"));
  }

  @Test
  @DisplayName("a notice two profiles matched is listed once, with its best score")
  void oneEntryPerNotice() {
    DigestCandidate viaA = candidate("1", PROFILE_A, 60, NOW.plus(Duration.ofDays(3)));
    DigestCandidate viaB = candidate("1", PROFILE_B, 85, NOW.plus(Duration.ofDays(3)));

    Digest digest = policy.compose(COMPANY, TO, List.of(viaA, viaB), NOW).orElseThrow();

    assertThat(digest.entries())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.score()).isEqualTo(Score.of(85));
              assertThat(entry.profileKeywords()).isEqualTo(viaB.profileKeywords());
            });
    assertThat(digest.covered()).containsExactlyInAnyOrder(viaA.matchId(), viaB.matchId());
  }

  @Test
  @DisplayName("past the limit, the rest is counted and covered, so it is not sent again later")
  void theRestIsCountedAndCovered() {
    List<DigestCandidate> five = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      five.add(candidate(String.valueOf(i), PROFILE_A, 50 + i, NOW.plus(Duration.ofDays(1))));
    }

    Digest digest = policy.compose(COMPANY, TO, five, NOW).orElseThrow();

    assertThat(digest.entries())
        .extracting(DigestEntry::procurement)
        .containsExactly(number("5"), number("4"), number("3"));
    assertThat(digest.omitted()).isEqualTo(2);
    assertThat(digest.covered()).hasSize(5);
  }

  @Test
  @DisplayName("a limit below one is refused")
  void limitMustBePositive() {
    assertThatThrownBy(() -> new DigestPolicy(0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("the digest knows whom it is for")
  void carriesItsAddressee() {
    Digest digest =
        policy
            .compose(COMPANY, TO, List.of(candidate("1", PROFILE_A, 70, NOW.plusSeconds(60))), NOW)
            .orElseThrow();

    assertThat(digest.company()).isEqualTo(COMPANY);
    assertThat(digest.recipient()).isEqualTo(TO);
  }

  @Test
  @DisplayName("a digest without entries cannot be built")
  void aDigestHasEntries() {
    assertThatThrownBy(() -> new Digest(COMPANY, TO, List.of(), 0, java.util.Set.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static PncpControlNumber number(String sequence) {
    return new PncpControlNumber("12345678000195-1-" + sequence + "/2026");
  }

  private static DigestCandidate candidate(
      String sequence, SearchProfileId profile, int score, Instant closesAt) {
    PncpControlNumber procurement = number(sequence);
    return new DigestCandidate(
        MatchId.of(procurement, profile),
        procurement,
        "Aquisição de material " + sequence,
        BrazilianState.SP,
        Optional.of(MonetaryValue.of("1000")),
        "Pregão - Eletrônico",
        closesAt,
        Score.of(score),
        List.of("perfil-" + profile.value().toString().substring(0, 4)));
  }
}
