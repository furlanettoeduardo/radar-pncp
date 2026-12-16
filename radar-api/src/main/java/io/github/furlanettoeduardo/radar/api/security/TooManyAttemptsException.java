package io.github.furlanettoeduardo.radar.api.security;

import java.time.Duration;

/** Tried too often, or while too many others were trying. Carries how long to wait. */
public final class TooManyAttemptsException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final Duration retryAfter;

  TooManyAttemptsException(Duration retryAfter) {
    super("too many attempts, try again later");
    this.retryAfter = retryAfter;
  }

  public Duration retryAfter() {
    return retryAfter;
  }
}
