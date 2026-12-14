package io.github.furlanettoeduardo.radar.domain.notification;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Decides what one company's digest says.
 *
 * <ul>
 *   <li>Only notices still open: a closed one is history, not an opportunity.
 *   <li>One entry per notice, however many of the company's profiles matched it, carrying the best
 *       score and the profile that gave it.
 *   <li>Best score first, then the deadline that comes soonest, so the one to act on today is near
 *       the top.
 *   <li>At most {@code limit} entries. The rest are counted for an "and N more" line and covered
 *       all the same: a long digest is not read, and a notice held back for the next one would be
 *       older news there.
 * </ul>
 */
public final class DigestPolicy {

  /** Twenty fit on one screen of a phone's mail app without being a wall. */
  public static final int DEFAULT_LIMIT = 20;

  private static final Comparator<DigestCandidate> BEST_FIRST =
      Comparator.comparingInt((DigestCandidate candidate) -> candidate.score().value())
          .reversed()
          .thenComparing(DigestCandidate::proposalClosesAt)
          .thenComparing(candidate -> candidate.procurement().value())
          .thenComparing(candidate -> candidate.matchId().value());

  private final int limit;

  public DigestPolicy(int limit) {
    if (limit < 1) {
      throw new IllegalArgumentException("a digest must list at least one notice");
    }
    this.limit = limit;
  }

  public static DigestPolicy standard() {
    return new DigestPolicy(DEFAULT_LIMIT);
  }

  public Optional<Digest> compose(
      CompanyId company,
      EmailAddress recipient,
      Collection<DigestCandidate> candidates,
      Instant now) {
    Objects.requireNonNull(now, "a digest needs to know what is still open");
    Set<MatchId> covered = new HashSet<>();
    Map<PncpControlNumber, DigestCandidate> bestPerNotice = new LinkedHashMap<>();
    candidates.stream()
        .filter(candidate -> candidate.proposalClosesAt().isAfter(now))
        .sorted(BEST_FIRST)
        .forEach(
            candidate -> {
              covered.add(candidate.matchId());
              bestPerNotice.putIfAbsent(candidate.procurement(), candidate);
            });
    if (bestPerNotice.isEmpty()) {
      return Optional.empty();
    }
    List<DigestEntry> entries =
        bestPerNotice.values().stream().limit(limit).map(DigestEntry::of).toList();
    int omitted = bestPerNotice.size() - entries.size();
    return Optional.of(new Digest(company, recipient, entries, omitted, covered));
  }
}
