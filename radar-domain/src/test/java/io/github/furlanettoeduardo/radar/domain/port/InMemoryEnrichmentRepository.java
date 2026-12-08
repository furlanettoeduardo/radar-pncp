package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentKey;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The fake, held to {@link EnrichmentRepositoryContract} like the database adapter. */
public final class InMemoryEnrichmentRepository implements EnrichmentRepository {

  private final Map<EnrichmentKey, Classification> classifications = new ConcurrentHashMap<>();
  private final Map<EnrichmentKey, String> declines = new ConcurrentHashMap<>();
  private final Map<EnrichmentKey, Integer> failures = new ConcurrentHashMap<>();

  @Override
  public Optional<Classification> find(EnrichmentKey key) {
    return Optional.ofNullable(classifications.get(key));
  }

  @Override
  public boolean isDeclined(EnrichmentKey key) {
    return declines.containsKey(key);
  }

  @Override
  public void save(EnrichmentKey key, Classification classification) {
    classifications.putIfAbsent(key, classification);
  }

  @Override
  public int recordFailure(EnrichmentKey key, String reason, Instant at) {
    return failures.merge(key, 1, Integer::sum);
  }

  @Override
  public void recordDecline(EnrichmentKey key, String reason, Instant at) {
    declines.putIfAbsent(key, reason);
  }
}
