package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A misconfiguration fails at startup, where somebody is looking, not on the first hourly run. */
class EnrichmentPropertiesTest {

  private static EnrichmentProperties with(
      String model, long maxTokens, int callsPerDay, int batch, Duration timeout, int retries) {
    return new EnrichmentProperties(
        true, model, "low", maxTokens, callsPerDay, batch, timeout, retries, null, null);
  }

  private static final Duration MINUTE = Duration.ofMinutes(1);

  @Test
  @DisplayName("a model must be named")
  void aModelMustBeNamed() {
    assertThatThrownBy(() -> with(" ", 2048, 200, 20, MINUTE, 2))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> with(null, 2048, 200, 20, MINUTE, 2))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("the numbers that bound a call must be positive")
  void theBoundsMustBePositive() {
    assertThatThrownBy(() -> with("m", 0, 200, 20, MINUTE, 2))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> with("m", 2048, 200, 0, MINUTE, 2))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> with("m", 2048, 200, 20, Duration.ZERO, 2))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> with("m", 2048, 200, 20, Duration.ofSeconds(-1), 2))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("a ceiling of zero pauses enrichment, and a negative one is a mistake")
  void aZeroCeilingIsAllowedANegativeOneIsNot() {
    assertThat(with("m", 2048, 0, 20, MINUTE, 2).callsPerDay()).isZero();
    assertThatThrownBy(() -> with("m", 2048, -1, 20, MINUTE, 2))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("retries may be off, but not negative")
  void retriesMayBeOffButNotNegative() {
    assertThat(with("m", 2048, 200, 20, MINUTE, 0).maxRetries()).isZero();
    assertThatThrownBy(() -> with("m", 2048, 200, 20, MINUTE, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("an absent address or key reads as blank, never as null")
  void absentValuesReadAsBlank() {
    EnrichmentProperties properties = with("m", 2048, 200, 20, MINUTE, 2);

    assertThat(properties.baseUrl()).isEmpty();
    assertThat(properties.hasApiKey()).isFalse();
    assertThat(properties.toString()).contains("apiKey=(not set)");
  }
}
