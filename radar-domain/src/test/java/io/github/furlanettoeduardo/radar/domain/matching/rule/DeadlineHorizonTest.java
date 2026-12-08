package io.github.furlanettoeduardo.radar.domain.matching.rule;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DeadlineHorizonTest {

  @Test
  @DisplayName("a NaN floor strength is rejected rather than slipping past the range check")
  void aNotANumberFloorIsRejected() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new DeadlineHorizon(Duration.ofDays(14), Duration.ofDays(2), Double.NaN));
  }
}
