package io.github.furlanettoeduardo.radar.ingestion.pncp;

import java.io.Serial;

/**
 * A fetch that never reached PNCP because its thread was interrupted while waiting for a turn: the
 * run's deadline, or a shutdown.
 *
 * <p>A {@link PncpUnavailableException} to callers, since the page was not fetched. Neither the
 * retry nor the circuit breaker counts it: nothing was asked of PNCP, so nothing about PNCP was
 * learned, and the breaker is shared across runs.
 */
public final class PncpCancelledException extends PncpUnavailableException {

  @Serial private static final long serialVersionUID = 1L;

  public PncpCancelledException(String message, Throwable cause) {
    super(message, cause);
  }
}
