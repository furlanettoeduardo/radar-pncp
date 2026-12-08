package io.github.furlanettoeduardo.radar.domain.port;

import org.junit.jupiter.api.DisplayName;

@DisplayName("in-memory SearchProfileRepository")
class InMemorySearchProfileRepositoryTest extends SearchProfileRepositoryContract {

  @Override
  protected SearchProfileRepository repository() {
    return new InMemorySearchProfileRepository();
  }
}
