package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.matching.Match;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.PotentialMatch;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Where matches and potential matches are kept.
 *
 * <p>Both writes are upserts by construction: an id is derived from the procurement and profile it
 * is about, so re-scoring the same pair overwrites rather than accumulating. A pair is either a
 * match or a potential match, never both: saving one replaces the other.
 *
 * <p>Saving a verdict identical to the one kept, apart from when it was reached, changes nothing:
 * the evaluation time is when the verdict was first reached, and an hourly re-score that changes
 * nothing must not rewrite every row it touches.
 */
public interface MatchRepository {

  void save(Match match);

  void savePotential(PotentialMatch potential);

  /** Forgets whatever was kept for the pair. Removing a pair nothing was kept for is fine. */
  void remove(MatchId id);

  Optional<Match> findById(MatchId id);

  /** A profile's matches, best score first. Potential matches are not among them. */
  List<Match> findByProfile(SearchProfileId profile);

  /** A profile's potential matches, highest ceiling first. */
  List<PotentialMatch> findPotentialByProfile(SearchProfileId profile);

  /**
   * The ids of everything kept for a profile, matches and potential matches alike. Ids only, so a
   * matching run can tell what to remove without reading every breakdown back.
   */
  Set<MatchId> keptIds(SearchProfileId profile);
}
