package io.github.furlanettoeduardo.radar.domain.port;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What every {@link EnrichmentBudget} must do.
 *
 * <p>A rolling window rather than a calendar day. A daily allowance that resets at midnight lets
 * twice the allowance be spent across the hour either side of it, and a cost ceiling that can be
 * doubled by timing is not a ceiling. A rolling window also needs no calendar date at all, so it
 * cannot disagree with Brasilia about which day it is.
 */
public abstract class EnrichmentBudgetContract {

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");

  /** A fresh budget allowing {@code calls} calls in any 24 hours. */
  protected abstract EnrichmentBudget budget(int calls);

  @Test
  @DisplayName("calls are allowed up to the limit, and refused after it")
  void callsAreAllowedUpToTheLimit() {
    EnrichmentBudget budget = budget(2);

    assertThat(budget.tryAcquire(NOW)).isTrue();
    assertThat(budget.tryAcquire(NOW.plusSeconds(1))).isTrue();
    assertThat(budget.tryAcquire(NOW.plusSeconds(2))).isFalse();
  }

  @Test
  @DisplayName("a call stops counting 24 hours after it was made")
  void aCallStopsCountingAfterADay() {
    EnrichmentBudget budget = budget(1);
    budget.tryAcquire(NOW);

    assertThat(budget.tryAcquire(NOW.plus(Duration.ofHours(23)))).isFalse();
    assertThat(budget.tryAcquire(NOW.plus(Duration.ofHours(24)).plusSeconds(1))).isTrue();
  }

  @Test
  @DisplayName("a refused call does not count against the next window")
  void aRefusedCallDoesNotCount() {
    EnrichmentBudget budget = budget(1);
    budget.tryAcquire(NOW);
    budget.tryAcquire(NOW.plus(Duration.ofHours(12)));

    assertThat(budget.tryAcquire(NOW.plus(Duration.ofHours(24)).plusSeconds(1))).isTrue();
  }

  @Test
  @DisplayName("a budget of zero allows nothing, which is how enrichment is paused")
  void aZeroBudgetAllowsNothing() {
    assertThat(budget(0).tryAcquire(NOW)).isFalse();
  }
}
