package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import java.time.Instant;
import java.util.Optional;

/**
 * Where classifications and refusals are kept, by the text they are about.
 *
 * <p>This is the enrichment cache. It lives in PostgreSQL rather than in a separate store because
 * it is small, it is read by the same queries that read procurements, and a second store would be a
 * second client in a 256 MB heap. See ADR 0015.
 */
public interface EnrichmentRepository {

  Optional<Classification> find(EnrichmentKey key);

  boolean isDeclined(EnrichmentKey key);

  /** Keeps the first classification of a key; a later one for the same key is ignored. */
  void save(EnrichmentKey key, Classification classification);

  /**
   * Counts one more unusable answer for this text under this prompt.
   *
   * @return how many unusable answers the key has had, this one included
   */
  int recordFailure(EnrichmentKey key, String reason, Instant at);

  /** Remembers that this text was refused under this prompt. Idempotent. */
  void recordDecline(EnrichmentKey key, String reason, Instant at);
}
