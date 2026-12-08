package io.github.furlanettoeduardo.radar.domain.matching;

import java.util.Objects;

/** What to keep for one procurement and profile pair, as {@link ProcurementMatching} decided. */
public sealed interface MatchingDecision {

  /** At or over the threshold: a match to show. */
  record Matched(Match match) implements MatchingDecision {

    public Matched {
      Objects.requireNonNull(match, "a matched decision must carry the match");
    }
  }

  /** Below the threshold, and enrichment could lift it over: worth a model call. */
  record Potential(PotentialMatch match) implements MatchingDecision {

    public Potential {
      Objects.requireNonNull(match, "a potential decision must carry the potential match");
    }
  }

  /** Nothing to keep. Anything kept for the pair before is now stale and should go. */
  record NoMatch(MatchId id, String reason) implements MatchingDecision {

    public NoMatch {
      Objects.requireNonNull(id, "a no-match decision must name the pair");
      Objects.requireNonNull(reason, "a no-match decision must say why");
    }
  }
}
