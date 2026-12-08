package io.github.furlanettoeduardo.radar.api.matching;

import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchingDecision;
import io.github.furlanettoeduardo.radar.domain.matching.ProcurementMatching;
import io.github.furlanettoeduardo.radar.domain.matching.ScoringSubject;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * One matching run: every open procurement scored against every profile, and only what is worth
 * keeping written.
 *
 * <p>A full re-score of the open window rather than an incremental one. What changes a score is a
 * new procurement, a new classification, an edited profile, or time passing, since the deadline
 * rule reads the clock; tracking each of those to re-score only the affected pairs would be four
 * change feeds to keep right. At the measured intake the open window is a few thousand notices, and
 * scoring is arithmetic over rows already in memory. See ADR 0017 for where this stops being true.
 *
 * <p>A match or a potential match is upserted, and the repository writes it only if the verdict
 * changed; a pair that no longer holds is removed only if something was kept for it. A run over an
 * unchanged window therefore writes nothing. Each profile is one transaction, and a profile whose
 * results cannot be stored is skipped without stopping the others.
 */
public final class MatchingJob {

  private static final Logger LOG = LoggerFactory.getLogger(MatchingJob.class);

  private final ScoringSubjects subjects;
  private final SearchProfileRepository profiles;
  private final MatchRepository matches;
  private final ProcurementMatching matching;
  private final TransactionOperations transactions;
  private final Clock clock;
  private final Counter matchedCounter;
  private final Counter potentialCounter;
  private final Counter removedCounter;

  public MatchingJob(
      ScoringSubjects subjects,
      SearchProfileRepository profiles,
      MatchRepository matches,
      ProcurementMatching matching,
      TransactionOperations transactions,
      Clock clock,
      MeterRegistry meters) {
    this.subjects = Objects.requireNonNull(subjects, "a job needs something to score");
    this.profiles = Objects.requireNonNull(profiles, "a job needs profiles to score against");
    this.matches = Objects.requireNonNull(matches, "a job needs somewhere to keep matches");
    this.matching = Objects.requireNonNull(matching, "a job needs the matching decision");
    this.transactions = Objects.requireNonNull(transactions, "a job needs transactions");
    this.clock = Objects.requireNonNull(clock, "a job needs a clock");
    Objects.requireNonNull(meters, "a job needs somewhere to count");
    this.matchedCounter = decisions(meters, "matched");
    this.potentialCounter = decisions(meters, "potential");
    this.removedCounter = decisions(meters, "removed");
  }

  private static Counter decisions(MeterRegistry meters, String decision) {
    return Counter.builder("radar.matching.decisions")
        .description("What matching runs kept or removed, by kind")
        .tag("decision", decision)
        .register(meters);
  }

  public MatchingReport run() {
    Instant now = clock.instant();
    List<ScoringSubject> open;
    List<SearchProfile> all;
    try {
      open = subjects.open(now);
      all = profiles.findAll();
    } catch (DataAccessException failure) {
      LOG.error("matching could not read what to score: {}", failure.toString());
      return new MatchingReport(0, 0, 0, 0, 0, Optional.of("reading failed"));
    }

    Tally tally = new Tally();
    for (SearchProfile profile : all) {
      Tally forProfile = new Tally();
      try {
        // One transaction per profile: its results land together or not at all, and a run over
        // thousands of pairs commits once per profile rather than once per row.
        transactions.executeWithoutResult(status -> score(profile, open, now, forProfile));
        tally.add(forProfile);
      } catch (RuntimeException failure) {
        // One profile's results could not be stored: deleted mid-run, or a row that no longer
        // reads. The others are still scored; this one keeps what it had until the next run.
        tally.failedProfiles++;
        LOG.error("matching skipped profile {}: {}", profile.id().value(), failure.toString());
      }
    }
    count(tally.matched, tally.potential, tally.removed);
    return new MatchingReport(
        tally.pairs,
        tally.matched,
        tally.potential,
        tally.removed,
        tally.failedProfiles,
        Optional.empty());
  }

  private void score(SearchProfile profile, List<ScoringSubject> open, Instant now, Tally tally) {
    Set<MatchId> kept = matches.keptIds(profile.id());
    for (ScoringSubject subject : open) {
      tally.pairs++;
      switch (matching.decide(subject, profile, now)) {
        case MatchingDecision.Matched decision -> {
          matches.save(decision.match());
          tally.matched++;
        }
        case MatchingDecision.Potential decision -> {
          matches.savePotential(decision.match());
          tally.potential++;
        }
        case MatchingDecision.NoMatch decision -> {
          if (kept.contains(decision.id())) {
            matches.remove(decision.id());
            tally.removed++;
          }
        }
      }
    }
  }

  private static final class Tally {
    private int pairs;
    private int matched;
    private int potential;
    private int removed;
    private int failedProfiles;

    void add(Tally other) {
      pairs += other.pairs;
      matched += other.matched;
      potential += other.potential;
      removed += other.removed;
    }
  }

  private void count(int matched, int potential, int removed) {
    matchedCounter.increment(matched);
    potentialCounter.increment(potential);
    removedCounter.increment(removed);
  }
}
