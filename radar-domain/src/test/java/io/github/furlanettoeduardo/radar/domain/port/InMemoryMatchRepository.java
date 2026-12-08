package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.matching.Match;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.PotentialMatch;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The fake, held to {@link MatchRepositoryContract} like the database adapter. */
public final class InMemoryMatchRepository implements MatchRepository {

  private final Map<MatchId, Match> matches = new ConcurrentHashMap<>();
  private final Map<MatchId, PotentialMatch> potentials = new ConcurrentHashMap<>();

  @Override
  public synchronized void save(Match match) {
    potentials.remove(match.id());
    Match kept = matches.get(match.id());
    if (kept != null && sameVerdict(kept, match)) {
      return;
    }
    matches.put(match.id(), match);
  }

  @Override
  public synchronized void savePotential(PotentialMatch potential) {
    matches.remove(potential.id());
    PotentialMatch kept = potentials.get(potential.id());
    if (kept != null
        && kept.score().equals(potential.score())
        && kept.ceiling().equals(potential.ceiling())
        && kept.reasons().equals(potential.reasons())) {
      return;
    }
    potentials.put(potential.id(), potential);
  }

  private static boolean sameVerdict(Match kept, Match incoming) {
    return kept.score().equals(incoming.score())
        && kept.evidenceCoverage().equals(incoming.evidenceCoverage())
        && kept.reasons().equals(incoming.reasons());
  }

  @Override
  public synchronized Set<MatchId> keptIds(SearchProfileId profile) {
    Set<MatchId> ids = new HashSet<>();
    matches.values().stream()
        .filter(match -> match.profile().equals(profile))
        .forEach(match -> ids.add(match.id()));
    potentials.values().stream()
        .filter(potential -> potential.profile().equals(profile))
        .forEach(potential -> ids.add(potential.id()));
    return ids;
  }

  @Override
  public synchronized void remove(MatchId id) {
    matches.remove(id);
    potentials.remove(id);
  }

  @Override
  public Optional<Match> findById(MatchId id) {
    return Optional.ofNullable(matches.get(id));
  }

  @Override
  public List<Match> findByProfile(SearchProfileId profile) {
    return matches.values().stream()
        .filter(match -> match.profile().equals(profile))
        .sorted(Comparator.comparing((Match match) -> match.score().value()).reversed())
        .toList();
  }

  @Override
  public List<PotentialMatch> findPotentialByProfile(SearchProfileId profile) {
    return potentials.values().stream()
        .filter(potential -> potential.profile().equals(profile))
        .sorted(Comparator.comparing((PotentialMatch p) -> p.ceiling().value()).reversed())
        .toList();
  }
}
