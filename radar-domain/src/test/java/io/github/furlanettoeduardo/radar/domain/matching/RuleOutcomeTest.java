package io.github.furlanettoeduardo.radar.domain.matching;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RuleOutcomeTest {

  @Test
  @DisplayName("a contribution's strength must be a number within [0,1], and NaN is not one")
  void aNotANumberStrengthIsRejected() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new RuleOutcome.Contributed(Double.NaN, "fired"));
  }
}
