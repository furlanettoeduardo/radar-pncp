package io.github.furlanettoeduardo.radar.domain.notification;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A digest that did not go out says why, because somebody will have to read it in the logs. */
class DeliveryOutcomeTest {

  @Test
  @DisplayName("a rejected digest says why")
  void aRejectionSaysWhy() {
    assertThatThrownBy(() -> new DeliveryOutcome.Rejected(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeliveryOutcome.Rejected(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("an undelivered digest says why")
  void anOutageSaysWhy() {
    assertThatThrownBy(() -> new DeliveryOutcome.Unavailable(""))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
