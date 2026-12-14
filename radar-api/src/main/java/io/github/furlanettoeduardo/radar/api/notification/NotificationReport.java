package io.github.furlanettoeduardo.radar.api.notification;

import java.util.Objects;
import java.util.Optional;

/**
 * What one notification run did.
 *
 * @param companies companies that had something pending
 * @param sent digests the mail server accepted
 * @param notices notices listed or counted in the digests sent
 * @param rejected digests the mail server refused, left for the next run
 * @param unrecorded digests delivered whose matches could not be recorded, so they may be repeated
 * @param stopped why the run ended early, if it did
 */
public record NotificationReport(
    int companies, int sent, int notices, int rejected, int unrecorded, Optional<String> stopped) {

  public NotificationReport {
    Objects.requireNonNull(stopped, "use Optional.empty() for a run that finished");
  }
}
