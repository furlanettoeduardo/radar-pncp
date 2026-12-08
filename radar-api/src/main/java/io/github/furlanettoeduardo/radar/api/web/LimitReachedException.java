package io.github.furlanettoeduardo.radar.api.web;

/**
 * A request that would take a company past a limit it has. A 409: the request is fine, the state is
 * not.
 */
public class LimitReachedException extends RuntimeException {

  public LimitReachedException(String limit) {
    super(limit, null, false, false);
  }
}
