package io.github.furlanettoeduardo.radar.domain.matching;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PotentialMatchTest {

  private static final PncpControlNumber PROCUREMENT =
      new PncpControlNumber("44935278000126-1-000343/2025");
  private static final SearchProfileId PROFILE = new SearchProfileId(UUID.randomUUID());
  private static final List<MatchReason> REASONS =
      List.of(new MatchReason(RuleId.SEGMENT, new RuleOutcome.Pending("not enriched yet"), 0));

  @Test
  @DisplayName("a ceiling below the score is not a ceiling")
  void theCeilingIsNotBelowTheScore() {
    assertThatThrownBy(
            () ->
                new PotentialMatch(
                    MatchId.of(PROCUREMENT, PROFILE),
                    PROCUREMENT,
                    PROFILE,
                    Score.of(60),
                    Score.of(50),
                    REASONS,
                    Instant.EPOCH))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("its id is derived from the pair, as a match's is")
  void itsIdIsDerived() {
    assertThatThrownBy(
            () ->
                new PotentialMatch(
                    new MatchId(UUID.randomUUID()),
                    PROCUREMENT,
                    PROFILE,
                    Score.of(40),
                    Score.of(70),
                    REASONS,
                    Instant.EPOCH))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("a potential match explains itself")
  void itExplainsItself() {
    assertThatThrownBy(
            () ->
                new PotentialMatch(
                    MatchId.of(PROCUREMENT, PROFILE),
                    PROCUREMENT,
                    PROFILE,
                    Score.of(40),
                    Score.of(70),
                    List.of(),
                    Instant.EPOCH))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
