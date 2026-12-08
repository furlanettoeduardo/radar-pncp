package io.github.furlanettoeduardo.radar.api.matching;

import java.util.Objects;
import java.util.Optional;

/**
 * What one matching run did.
 *
 * @param pairs procurement and profile pairs scored
 * @param matched pairs kept as matches
 * @param potential pairs kept as potential matches, for enrichment to aim at
 * @param removed pairs kept by an earlier run that no longer hold
 * @param failedProfiles profiles whose results could not be stored, left as they were
 * @param failure why the run ended before scoring anything, if it did
 */
public record MatchingReport(
    int pairs,
    int matched,
    int potential,
    int removed,
    int failedProfiles,
    Optional<String> failure) {

  public MatchingReport {
    Objects.requireNonNull(failure, "use Optional.empty() for a run that finished");
  }
}
