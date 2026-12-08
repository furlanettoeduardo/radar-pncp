package io.github.furlanettoeduardo.radar.domain.enrichment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClassificationTest {

  private static final Instant AT = Instant.parse("2026-12-08T12:00:00Z");

  @Test
  @DisplayName("a classification names the model that produced it, so a bad batch can be traced")
  void aClassificationNamesItsModel() {
    assertThatThrownBy(
            () -> new Classification(ProcurementSegment.IT_SERVICES, Confidence.of(0.9), " ", AT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("every part of a classification is required")
  void everyPartIsRequired() {
    assertThatThrownBy(() -> new Classification(null, Confidence.of(0.9), "m", AT))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Classification(ProcurementSegment.OTHER, null, "m", AT))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new Classification(ProcurementSegment.OTHER, Confidence.of(0.9), null, AT))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new Classification(ProcurementSegment.OTHER, Confidence.of(0.9), "m", null))
        .isInstanceOf(NullPointerException.class);
  }
}
