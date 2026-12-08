package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import java.util.Objects;
import java.util.Optional;

/**
 * What one enrichment run did.
 *
 * @param considered procurements the run looked at
 * @param classified texts sent and classified
 * @param cacheHits procurements answered from a classification already kept, at no cost
 * @param declined texts sent and declined, now remembered, plus texts declined on earlier runs
 * @param failed texts whose answer was unusable this time, counted towards a decline
 * @param stoppedBecause why the run ended before its batch did, if it did
 */
public record EnrichmentReport(
    int considered,
    int classified,
    int cacheHits,
    int declined,
    int failed,
    Optional<String> stoppedBecause) {

  public EnrichmentReport {
    Objects.requireNonNull(
        stoppedBecause, "use Optional.empty() for a run that finished its batch");
  }
}
