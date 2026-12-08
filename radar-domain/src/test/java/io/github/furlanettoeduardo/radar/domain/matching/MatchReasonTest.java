package io.github.furlanettoeduardo.radar.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * One line of a breakdown must not claim points its outcome could not have earned. A rule that was
 * silent, pending or unavailable earned nothing, and a line saying otherwise is a breakdown that
 * does not add up.
 */
class MatchReasonTest {

  @Test
  @DisplayName("a contribution may carry points")
  void aContributionCarriesPoints() {
    assertThat(
            new MatchReason(RuleId.KEYWORD, new RuleOutcome.Contributed(1.0, "hit"), 30).points())
        .isEqualTo(30);
  }

  @Test
  @DisplayName("an outcome that did not fire cannot carry points")
  void onlyAContributionEarnsPoints() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new MatchReason(RuleId.KEYWORD, new RuleOutcome.Silent("none"), 30));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new MatchReason(RuleId.SEGMENT, new RuleOutcome.Pending("later"), 1));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new MatchReason(RuleId.ESTIMATED_VALUE, new RuleOutcome.Unavailable("hidden"), 1));
  }

  @Test
  @DisplayName("a disqualification is never a line of a breakdown, because it ends evaluation")
  void aDisqualificationIsNotAReason() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new MatchReason(
                    RuleId.PROPOSAL_DEADLINE, new RuleOutcome.Disqualified("closed"), 0));
  }
}
