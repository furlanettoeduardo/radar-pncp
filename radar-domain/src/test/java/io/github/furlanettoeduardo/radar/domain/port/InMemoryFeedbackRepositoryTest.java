package io.github.furlanettoeduardo.radar.domain.port;

import org.junit.jupiter.api.DisplayName;

@DisplayName("in-memory FeedbackRepository")
class InMemoryFeedbackRepositoryTest extends FeedbackRepositoryContract {

  @Override
  protected FeedbackRepository repository() {
    return new InMemoryFeedbackRepository();
  }
}
