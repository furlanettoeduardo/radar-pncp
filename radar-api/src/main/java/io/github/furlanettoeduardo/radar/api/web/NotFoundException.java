package io.github.furlanettoeduardo.radar.api.web;

/**
 * A resource that does not exist, or that belongs to another company. The two are the same answer
 * on purpose, so a response never confirms that someone else's id is real.
 */
public class NotFoundException extends RuntimeException {

  public NotFoundException(String what) {
    super(what + " was not found", null, false, false);
  }
}
