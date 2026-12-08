package io.github.furlanettoeduardo.radar.domain.matching;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A pair below its profile's threshold that enrichment could still lift over it.
 *
 * <p>Kept so that enrichment can be spent where it changes an answer, as ADR 0006 intended: the
 * {@code ceiling} is what the score would be if every pending rule fired in full, so a potential
 * match with a high ceiling is the best use of the next model call. Not shown to anyone as a match;
 * it is not one yet, and may never be.
 */
public record PotentialMatch(
    MatchId id,
    PncpControlNumber procurement,
    SearchProfileId profile,
    Score score,
    Score ceiling,
    List<MatchReason> reasons,
    Instant evaluatedAt) {

  public PotentialMatch {
    Objects.requireNonNull(id, "a potential match must have an id");
    Objects.requireNonNull(procurement, "a potential match must reference a procurement");
    Objects.requireNonNull(profile, "a potential match must reference a search profile");
    Objects.requireNonNull(score, "a potential match must carry its score");
    Objects.requireNonNull(ceiling, "a potential match must carry its ceiling");
    Objects.requireNonNull(reasons, "a potential match must carry its reasons");
    Objects.requireNonNull(evaluatedAt, "a potential match must record when it was evaluated");
    if (!id.equals(MatchId.of(procurement, profile))) {
      throw new IllegalArgumentException(
          "a potential match's id is derived from its procurement and profile");
    }
    if (!ceiling.isAtLeast(score)) {
      throw new IllegalArgumentException(
          "a ceiling of %d is below the score of %d".formatted(ceiling.value(), score.value()));
    }
    if (reasons.isEmpty()) {
      throw new IllegalArgumentException("a potential match without reasons is not explainable");
    }
    reasons = List.copyOf(reasons);
  }
}
