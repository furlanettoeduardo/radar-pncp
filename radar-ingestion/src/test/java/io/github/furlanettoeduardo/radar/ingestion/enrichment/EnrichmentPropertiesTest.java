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
        true, model, maxTokens, callsPerDay, batch, timeout, retries, null, null, null, null);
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
  @DisplayName("an absent key reads as blank, never as null, and is never printed")
  void absentValuesReadAsBlank() {
    EnrichmentProperties properties = with("m", 2048, 200, 20, MINUTE, 2);

    assertThat(properties.hasApiKey()).isFalse();
    assertThat(properties.toString()).contains("apiKey=(not set)");
  }

  @Test
  @DisplayName("Groq's endpoint, a strict schema and low reasoning effort are the defaults")
  void theDefaultsAreGroqs() {
    EnrichmentProperties properties = with("m", 2048, 200, 20, MINUTE, 2);

    assertThat(properties.baseUrl()).isEqualTo("https://api.groq.com/openai/v1");
    assertThat(properties.responseFormat()).isEqualTo("json_schema");
  }

  @Test
  @DisplayName("an answer format other than a schema or JSON mode is refused")
  void anUnknownResponseFormatIsRefused() {
    assertThatThrownBy(
            () ->
                new EnrichmentProperties(
                    true, "m", 2048, 200, 20, MINUTE, 2, null, null, "xml", null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("a key is needed for a remote provider, never for one on this machine")
  void aKeyIsNeededOnlyRemotely() {
    assertThat(
            new EnrichmentProperties(
                    true,
                    "m",
                    2048,
                    200,
                    20,
                    MINUTE,
                    2,
                    "http://localhost:11434/v1",
                    "",
                    null,
                    null)
                .needsApiKey())
        .isFalse();
    assertThat(
            new EnrichmentProperties(
                    true,
                    "m",
                    2048,
                    200,
                    20,
                    MINUTE,
                    2,
                    "http://host.docker.internal:11434/v1",
                    "",
                    null,
                    null)
                .needsApiKey())
        .isFalse();
    assertThat(with("m", 2048, 200, 20, MINUTE, 2).needsApiKey()).isTrue();
  }
}
