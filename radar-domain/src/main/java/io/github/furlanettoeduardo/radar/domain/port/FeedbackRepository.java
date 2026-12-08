package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.feedback.Feedback;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import java.util.List;

/**
 * Where users' verdicts on matches are kept.
 *
 * <p>Append only. A verdict is an event: a user changing their mind is a second entry, and the
 * first one is still information about how a match was received when it was new.
 */
public interface FeedbackRepository {

  void record(Feedback feedback);

  /** Every verdict on the match, oldest first; the last one is the user's current view. */
  List<Feedback> findByMatch(MatchId match);
}
