package io.github.furlanettoeduardo.radar.domain.enrichment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Why a provider did not classify a text matters, because the two reasons call for opposite
 * reactions: a decline is about this text and will not change by asking again, an outage is about
 * the provider and says nothing about the text.
 */
class EnrichmentOutcomeTest {

  @Test
  @DisplayName("a decline says why, because it is final for that text")
  void aDeclineSaysWhy() {
    assertThatThrownBy(() -> new EnrichmentOutcome.Declined(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EnrichmentOutcome.Declined(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("an outage says why, because somebody will have to look at it")
  void anOutageSaysWhy() {
    assertThatThrownBy(() -> new EnrichmentOutcome.Unavailable(""))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("a classified outcome carries its classification")
  void aClassifiedOutcomeCarriesItsClassification() {
    assertThatThrownBy(() -> new EnrichmentOutcome.Classified(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("a failed answer says why, because it counts towards a decline")
  void aFailureSaysWhy() {
    assertThatThrownBy(() -> new EnrichmentOutcome.Failed(" "))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
