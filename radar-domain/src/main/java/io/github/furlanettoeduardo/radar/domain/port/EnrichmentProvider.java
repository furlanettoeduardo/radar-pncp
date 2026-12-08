package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentOutcome;

/**
 * Where a classification comes from.
 *
 * <p>Takes the object description rather than the procurement. The cache is keyed on that text and
 * nothing else, so a provider that could read other fields could give two answers under one key,
 * and the cache would keep whichever came first. See ADR 0007.
 *
 * <p>Never throws for an expected failure. A model being unavailable, rate limited or unwilling is
 * part of the normal life of this path, and {@link EnrichmentOutcome} tells those apart.
 */
public interface EnrichmentProvider {

  /**
   * Which version of the question this provider asks. Raised whenever the prompt or the answer
   * format changes, which invalidates every classification kept under the old one.
   */
  int promptVersion();

  EnrichmentOutcome classify(String objectDescription);
}
