package io.github.furlanettoeduardo.radar.ingestion.pncp;

import java.io.Serial;

/**
 * PNCP answered 429: it is up, and asking this client to slow down.
 *
 * <p>Still a {@link PncpUnavailableException}, because to every caller it means the same thing: the
 * page was not fetched and asking again later is the answer. It is its own type for one reader, the
 * circuit breaker, which must not count it. A breaker that opened on rate limits would turn "wait
 * half a minute" into "skip every chunk for the next thirty seconds and report each one as an
 * outage", which is what the local run of 2026-12-14 logged.
 */
public final class PncpThrottledException extends PncpUnavailableException {

  @Serial private static final long serialVersionUID = 1L;

  public PncpThrottledException(String message) {
    super(message);
  }
}
