package io.github.furlanettoeduardo.radar.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A match is identified by the pair it is about, so that scoring the same pair again is an upsert
 * rather than a second row. That promise is only worth something if a match with any other identity
 * cannot be built.
 */
class MatchTest {

  private static final PncpControlNumber PROCUREMENT =
      new PncpControlNumber("44935278000126-1-000343/2025");
  private static final SearchProfileId PROFILE =
      new SearchProfileId(UUID.fromString("7c1f4c8e-0000-4000-8000-000000000001"));
  private static final Instant NOW = Instant.parse("2026-09-22T12:00:00Z");

  private static MatchReason keyword() {
    return new MatchReason(RuleId.KEYWORD, new RuleOutcome.Contributed(1.0, "hit"), 30);
  }

  private static Match match(MatchId id, List<MatchReason> reasons) {
    return new Match(id, PROCUREMENT, PROFILE, Score.of(30), EvidenceCoverage.of(30), reasons, NOW);
  }

  @Test
  @DisplayName("a match whose id is derived from its pair is accepted")
  void aDerivedIdIsAccepted() {
    assertThat(match(MatchId.of(PROCUREMENT, PROFILE), List.of(keyword())).id())
        .isEqualTo(MatchId.of(PROCUREMENT, PROFILE));
  }

  @Test
  @DisplayName("a match with an arbitrary id is refused: it would be a second row for one pair")
  void anArbitraryIdIsRefused() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> match(new MatchId(UUID.randomUUID()), List.of(keyword())));
  }

  @Test
  @DisplayName("one rule cannot speak twice in one breakdown")
  void aRuleAppearsOnce() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> match(MatchId.of(PROCUREMENT, PROFILE), List.of(keyword(), keyword())));
  }
}
