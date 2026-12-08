package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.feedback.Feedback;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The fake, held to {@link FeedbackRepositoryContract} like the database adapter. */
public final class InMemoryFeedbackRepository implements FeedbackRepository {

  private final List<Feedback> recorded = new ArrayList<>();

  @Override
  public synchronized void record(Feedback feedback) {
    recorded.add(feedback);
  }

  @Override
  public synchronized List<Feedback> findByMatch(MatchId match) {
    return recorded.stream()
        .filter(feedback -> feedback.match().equals(match))
        .sorted(Comparator.comparing(Feedback::givenAt))
        .toList();
  }
}
