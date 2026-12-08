package io.github.furlanettoeduardo.radar.api.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.matching.RuleId;
import io.github.furlanettoeduardo.radar.domain.matching.RuleOutcome;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A breakdown to JSON and back. A breakdown that does not read back exactly is an error, never a
 * quietly emptied explanation behind a score.
 */
class ReasonsJsonTest {

  @Test
  @DisplayName("every kind of outcome survives the round trip, strengths to the last digit")
  void everyKindRoundTrips() {
    List<MatchReason> reasons =
        List.of(
            new MatchReason(RuleId.KEYWORD, new RuleOutcome.Contributed(0.1 + 0.2, "partial"), 9),
            new MatchReason(RuleId.SEGMENT, new RuleOutcome.Pending("not enriched yet"), 0),
            new MatchReason(RuleId.ESTIMATED_VALUE, new RuleOutcome.Unavailable("hidden"), 0),
            new MatchReason(RuleId.STATE, new RuleOutcome.Silent("outside SP"), 0));

    assertThat(ReasonsJson.read(ReasonsJson.write(reasons))).isEqualTo(reasons);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "not json",
        "{}",
        "[{\"rule\": \"KEYWORD\", \"outcome\": \"EXCELLENT\", \"reason\": \"x\", \"points\": 0}]",
        "[{\"rule\": \"KEYWORD\", \"outcome\": \"CONTRIBUTED\", \"reason\": \"x\", \"points\": 9}]",
        "[{\"rule\": \"KEYWORD\", \"outcome\": \"SILENT\", \"reason\": \"x\"}]",
        "[{\"outcome\": \"SILENT\", \"reason\": \"x\", \"points\": 0}]"
      })
  @DisplayName("a breakdown with an unknown outcome or a missing field does not read")
  void anIncompleteBreakdownDoesNotRead(String json) {
    assertThatThrownBy(() -> ReasonsJson.read(json)).isInstanceOf(IllegalStateException.class);
  }
}
