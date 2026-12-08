package io.github.furlanettoeduardo.radar.domain.port;

import java.time.Instant;

/**
 * The ceiling on model calls: at most a configured number in any 24 hours.
 *
 * <p>A rolling window rather than a calendar day. An allowance that resets at midnight can be spent
 * twice across the hour either side of it, and a ceiling that timing can double is not one. It also
 * needs no calendar date, so it cannot disagree with Brasilia about which day it is.
 */
public interface EnrichmentBudget {

  /**
   * Spends one call if the window has room for it.
   *
   * @return true if the call may be made, and is now counted; false if it may not.
   */
  boolean tryAcquire(Instant now);
}
