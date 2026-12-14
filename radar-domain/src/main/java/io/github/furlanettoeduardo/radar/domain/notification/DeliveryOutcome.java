package io.github.furlanettoeduardo.radar.domain.notification;

import java.util.Objects;

/**
 * What became of one digest.
 *
 * <p>Only {@link Delivered} marks its matches as sent. Both other outcomes leave them to the next
 * run, which is the safe side of the trade: a digest repeated after an outage is a nuisance, a
 * match never mentioned is an opportunity lost.
 *
 * <ul>
 *   <li>{@link Rejected}: the server refused this message, typically the address. Other companies
 *       are still worth trying.
 *   <li>{@link Unavailable}: the server could not be reached or would not let us in. Every other
 *       message would meet the same wall, so the run stops.
 * </ul>
 */
public sealed interface DeliveryOutcome {

  /** The mail server accepted the message. */
  record Delivered() implements DeliveryOutcome {}

  /** The mail server refused this message. */
  record Rejected(String reason) implements DeliveryOutcome {

    public Rejected {
      requireReason(reason);
    }
  }

  /** The mail server could not be used at all. */
  record Unavailable(String reason) implements DeliveryOutcome {

    public Unavailable {
      requireReason(reason);
    }
  }

  private static void requireReason(String reason) {
    Objects.requireNonNull(reason, "an undelivered digest must say why");
    if (reason.isBlank()) {
      throw new IllegalArgumentException("an undelivered digest must say why");
    }
  }
}
