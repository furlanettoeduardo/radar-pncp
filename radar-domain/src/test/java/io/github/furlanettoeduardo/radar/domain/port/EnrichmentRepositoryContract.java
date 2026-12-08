package io.github.furlanettoeduardo.radar.domain.port;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What every {@link EnrichmentRepository} must do, so that the fake the domain tests use and the
 * database adapter stay interchangeable.
 */
public abstract class EnrichmentRepositoryContract {

  // Whole microseconds, which is what TIMESTAMPTZ keeps.
  private static final Instant AT = Instant.parse("2026-12-08T12:00:00.123456Z");
  private static final EnrichmentKey KEY = EnrichmentKey.of("Aquisição de notebooks", 1);

  private static Classification classified(ProcurementSegment segment, double confidence) {
    return new Classification(segment, Confidence.of(confidence), "openai/gpt-oss-20b", AT);
  }

  /** A fresh, empty repository. */
  protected abstract EnrichmentRepository repository();

  @Test
  @DisplayName("a text nobody classified has no classification")
  void anUnknownKeyIsAbsent() {
    assertThat(repository().find(KEY)).isEmpty();
  }

  @Test
  @DisplayName("a classification is read back exactly as it was kept")
  void aClassificationRoundTrips() {
    EnrichmentRepository repository = repository();
    Classification kept = classified(ProcurementSegment.IT_HARDWARE, 0.875);

    repository.save(KEY, kept);

    assertThat(repository.find(KEY)).contains(kept);
  }

  @Test
  @DisplayName("the first classification of a key is the one kept")
  void theFirstClassificationIsKept() {
    EnrichmentRepository repository = repository();
    Classification first = classified(ProcurementSegment.IT_HARDWARE, 0.875);

    repository.save(KEY, first);
    repository.save(KEY, classified(ProcurementSegment.OFFICE_SUPPLIES, 0.5));

    assertThat(repository.find(KEY)).contains(first);
  }

  @Test
  @DisplayName("a key under another prompt version is another key")
  void anotherPromptVersionIsAnotherKey() {
    EnrichmentRepository repository = repository();
    repository.save(KEY, classified(ProcurementSegment.IT_HARDWARE, 0.875));

    assertThat(repository.find(new EnrichmentKey(KEY.textHash(), 2))).isEmpty();
  }

  @Test
  @DisplayName("a decline is remembered for its key and no other")
  void aDeclineIsRememberedForItsKey() {
    EnrichmentRepository repository = repository();

    repository.recordDecline(KEY, "refused", AT);

    assertThat(repository.isDeclined(KEY)).isTrue();
    assertThat(repository.isDeclined(new EnrichmentKey(KEY.textHash(), 2))).isFalse();
    assertThat(repository.find(KEY)).isEmpty();
  }

  @Test
  @DisplayName("declining a key twice is not an error")
  void decliningTwiceIsNotAnError() {
    EnrichmentRepository repository = repository();

    repository.recordDecline(KEY, "refused", AT);
    repository.recordDecline(KEY, "refused again", AT.plus(1, ChronoUnit.HOURS));

    assertThat(repository.isDeclined(KEY)).isTrue();
  }

  @Test
  @DisplayName("failures are counted per key, and the count is what comes back")
  void failuresAreCountedPerKey() {
    EnrichmentRepository repository = repository();

    assertThat(repository.recordFailure(KEY, "cut off", AT)).isEqualTo(1);
    assertThat(repository.recordFailure(KEY, "cut off again", AT.plus(1, ChronoUnit.HOURS)))
        .isEqualTo(2);
    assertThat(repository.recordFailure(new EnrichmentKey(KEY.textHash(), 2), "cut off", AT))
        .isEqualTo(1);
    assertThat(repository.isDeclined(KEY)).isFalse();
  }
}
