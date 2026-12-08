package io.github.furlanettoeduardo.radar.ingestion.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The coverage rule, on the type the job actually asks.
 *
 * <p>A date is settled only by a fetch that began after it closed. This is what decides whether a
 * completed chunk resolves a coverage gap, and the SQL in {@code detectGaps} applies the same rule
 * as {@code cycle_date > publication_date}.
 */
class DiscoveryChunkTest {

  private static final LocalDate CYCLE = LocalDate.of(2026, 9, 24);

  @Test
  @DisplayName("a date is covered only by a chunk whose cycle began after the date closed")
  void coverageRequiresACycleAfterTheDateClosed() {
    assertThat(
            DiscoveryChunk.scheduled(CYCLE, CYCLE.minusDays(1), 6, BrazilianState.SP).wouldCover())
        .as("the 23rd closed before this cycle began, so fetching it now settles it")
        .isTrue();
    assertThat(DiscoveryChunk.scheduled(CYCLE, CYCLE, 6, BrazilianState.SP).wouldCover())
        .as("today is still open: a fetch now is useful, but more will be published after it")
        .isFalse();
  }
}
