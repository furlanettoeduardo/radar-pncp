package io.github.furlanettoeduardo.radar.domain.port;

import org.junit.jupiter.api.DisplayName;

@DisplayName("in-memory MatchRepository")
class InMemoryMatchRepositoryTest extends MatchRepositoryContract {

  @Override
  protected MatchRepository repository() {
    return new InMemoryMatchRepository();
  }
}
