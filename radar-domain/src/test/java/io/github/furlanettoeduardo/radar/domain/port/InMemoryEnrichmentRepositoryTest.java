package io.github.furlanettoeduardo.radar.domain.port;

import org.junit.jupiter.api.DisplayName;

@DisplayName("in-memory EnrichmentRepository")
class InMemoryEnrichmentRepositoryTest extends EnrichmentRepositoryContract {

  @Override
  protected EnrichmentRepository repository() {
    return new InMemoryEnrichmentRepository();
  }
}
