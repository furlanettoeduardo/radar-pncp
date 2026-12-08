package io.github.furlanettoeduardo.radar.domain.matching;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import java.util.List;
import java.util.Objects;

/**
 * What the engine concluded. Three outcomes, kept apart on purpose.
 *
 * <p>Disqualified is not a very low score. No score is computed at all, and no weighting can undo
 * it. BelowThreshold did score, and says so, because a user tuning a profile needs to see the near
 * misses rather than have them silently discarded.
 */
public sealed interface ScoringResult {

  record Matched(Match match) implements ScoringResult {

    public Matched {
      Objects.requireNonNull(match, "a matched result must carry its match");
    }
  }

  record Disqualified(RuleId rule, String reason) implements ScoringResult {

    public Disqualified {
      Objects.requireNonNull(rule, "a disqualification must name the rule that made it");
      Objects.requireNonNull(reason, "a disqualification must say why");
      if (reason.isBlank()) {
        throw new IllegalArgumentException("a disqualification reason must not be blank");
      }
    }
  }

  /** Scored, and short of the profile's threshold. A near miss that reached it is not one. */
  record BelowThreshold(Score score, Score threshold, List<MatchReason> reasons)
      implements ScoringResult {

    public BelowThreshold {
      Objects.requireNonNull(score, "a near miss must carry its score");
      Objects.requireNonNull(threshold, "a near miss must carry the threshold it missed");
      Objects.requireNonNull(reasons, "a near miss must carry its breakdown");
      if (score.isAtLeast(threshold)) {
        throw new IllegalArgumentException(
            "a score of %d reaches the threshold of %d, so it is not below it"
                .formatted(score.value(), threshold.value()));
      }
      reasons = List.copyOf(reasons);
    }
  }
}
