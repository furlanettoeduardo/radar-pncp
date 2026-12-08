package io.github.furlanettoeduardo.radar.domain.enrichment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConfidenceTest {

  @Test
  @DisplayName("accepts the closed range from zero to one")
  void acceptsTheClosedRange() {
    assertThat(Confidence.of(0.0).value()).isZero();
    assertThat(Confidence.of(1.0).value()).isEqualTo(1.0);
  }

  @Test
  @DisplayName("rejects NaN, which every comparison answers false and every sum turns into NaN")
  void rejectsNotANumber() {
    // A NaN confidence would pass a check written as "below zero or above one", become a NaN
    // strength, turn the engine's running total into NaN and round the whole score to zero.
    assertThatIllegalArgumentException().isThrownBy(() -> Confidence.of(Double.NaN));
  }
}
