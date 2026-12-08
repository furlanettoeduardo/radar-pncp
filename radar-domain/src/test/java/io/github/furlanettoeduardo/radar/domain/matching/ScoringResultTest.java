package io.github.furlanettoeduardo.radar.domain.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScoringResultTest {

  private static MatchReason silentKeyword() {
    return new MatchReason(RuleId.KEYWORD, new RuleOutcome.Silent("no keyword found"), 0);
  }

  @Test
  @DisplayName("every result carries what it claims to carry")
  void resultsRefuseNulls() {
    assertThatNullPointerException().isThrownBy(() -> new ScoringResult.Matched(null));
    assertThatNullPointerException()
        .isThrownBy(() -> new ScoringResult.Disqualified(null, "closed"));
    assertThatNullPointerException()
        .isThrownBy(() -> new ScoringResult.BelowThreshold(Score.of(10), Score.of(50), null));
  }

  @Test
  @DisplayName("a disqualification says why")
  void aDisqualificationHasAReason() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ScoringResult.Disqualified(RuleId.PROPOSAL_DEADLINE, " "));
  }

  @Test
  @DisplayName("a near miss is below its threshold, or it is not a near miss")
  void belowThresholdIsBelowTheThreshold() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ScoringResult.BelowThreshold(
                    Score.of(80), Score.of(50), List.of(silentKeyword())));
  }

  @Test
  @DisplayName("a near miss keeps its own copy of the breakdown")
  void belowThresholdCopiesItsReasons() {
    List<MatchReason> reasons = new ArrayList<>(List.of(silentKeyword()));
    ScoringResult.BelowThreshold result =
        new ScoringResult.BelowThreshold(Score.of(10), Score.of(50), reasons);

    reasons.clear();

    assertThat(result.reasons()).hasSize(1);
  }
}
