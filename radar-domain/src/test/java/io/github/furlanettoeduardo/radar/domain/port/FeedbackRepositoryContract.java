package io.github.furlanettoeduardo.radar.domain.port;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.feedback.Feedback;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What every {@link FeedbackRepository} must do. Feedback is an event: a user changing their mind
 * is a second entry, not an edit of the first, so nothing here overwrites anything.
 */
public abstract class FeedbackRepositoryContract {

  private static final Instant FIRST = Instant.parse("2026-12-08T12:00:00.123456Z");
  private static final Instant LATER = Instant.parse("2026-12-09T08:30:00Z");

  protected abstract FeedbackRepository repository();

  private static MatchId aMatch() {
    return new MatchId(UUID.randomUUID());
  }

  @Test
  @DisplayName("a match nobody judged has no feedback")
  void anUnjudgedMatchHasNone() {
    assertThat(repository().findByMatch(aMatch())).isEmpty();
  }

  @Test
  @DisplayName("every verdict on a match is kept, oldest first, so a change of mind is visible")
  void everyVerdictIsKept() {
    FeedbackRepository repository = repository();
    MatchId match = aMatch();
    Feedback relevant = Feedback.relevant(match, FIRST);
    Feedback changedMind = Feedback.notRelevant(match, LATER);

    repository.record(changedMind);
    repository.record(relevant);

    assertThat(repository.findByMatch(match)).containsExactly(relevant, changedMind);
  }

  @Test
  @DisplayName("feedback on one match is not listed under another")
  void feedbackStaysWithItsMatch() {
    FeedbackRepository repository = repository();
    repository.record(Feedback.relevant(aMatch(), FIRST));

    assertThat(repository.findByMatch(aMatch())).isEmpty();
  }
}
