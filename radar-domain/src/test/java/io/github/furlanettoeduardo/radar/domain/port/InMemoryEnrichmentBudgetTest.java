package io.github.furlanettoeduardo.radar.domain.port;

import org.junit.jupiter.api.DisplayName;

@DisplayName("in-memory EnrichmentBudget")
class InMemoryEnrichmentBudgetTest extends EnrichmentBudgetContract {

  @Override
  protected EnrichmentBudget budget(int calls) {
    return new InMemoryEnrichmentBudget(calls);
  }
}
