package io.github.furlanettoeduardo.radar.domain.matching;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.matching.rule.DeadlineHorizon;
import io.github.furlanettoeduardo.radar.domain.matching.rule.EstimatedValueRule;
import io.github.furlanettoeduardo.radar.domain.matching.rule.KeywordMatchRule;
import io.github.furlanettoeduardo.radar.domain.matching.rule.ProposalDeadlineRule;
import io.github.furlanettoeduardo.radar.domain.matching.rule.SegmentMatchRule;
import io.github.furlanettoeduardo.radar.domain.matching.rule.StateMatchRule;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Decides what to keep for one procurement and profile pair.
 *
 * <p>The scoring engine says how good a pair is; this says what that means for storage. A match is
 * kept to be shown. A pair below the threshold is kept as a {@link PotentialMatch} only when the
 * rules still pending, today the segment that enrichment fills in, could lift it over: that is the
 * signal enrichment uses to spend its call ceiling where an answer changes something (ADR 0006, ADR
 * 0017). Anything else is not kept, and whatever was kept for the pair before is removed, so a
 * profile edit or a closed deadline cannot leave a stale match behind.
 */
public final class ProcurementMatching {

  private final ScoringEngine engine;
  private final WeightingScheme weights;

  public ProcurementMatching(ScoringEngine engine, WeightingScheme weights) {
    this.engine = Objects.requireNonNull(engine, "matching needs a scoring engine");
    this.weights = Objects.requireNonNull(weights, "matching needs the weights the engine uses");
  }

  /** The five rules at the weights of ADR 0005. */
  public static ProcurementMatching standard() {
    WeightingScheme weights = WeightingScheme.standard();
    return new ProcurementMatching(
        new ScoringEngine(
            List.of(
                new KeywordMatchRule(),
                new SegmentMatchRule(),
                new EstimatedValueRule(),
                new StateMatchRule(),
                new ProposalDeadlineRule(DeadlineHorizon.standard())),
            weights),
        weights);
  }

  public MatchingDecision decide(ScoringSubject subject, SearchProfile profile, Instant now) {
    Objects.requireNonNull(subject, "there is nothing to match");
    Objects.requireNonNull(profile, "there is nothing to match against");
    Objects.requireNonNull(now, "matching needs to know when it is");
    MatchId id = MatchId.of(subject.procurement().controlNumber(), profile.id());

    return switch (engine.evaluate(subject, profile, now)) {
      case ScoringResult.Matched matched -> new MatchingDecision.Matched(matched.match());
      case ScoringResult.Disqualified disqualified ->
          new MatchingDecision.NoMatch(id, disqualified.reason());
      case ScoringResult.BelowThreshold below -> {
        int pending =
            below.reasons().stream()
                .filter(reason -> reason.outcome() instanceof RuleOutcome.Pending)
                .mapToInt(reason -> weights.weightOf(reason.rule()))
                .sum();
        Score ceiling = Score.of(Math.min(100, below.score().value() + pending));
        if (pending > 0 && ceiling.isAtLeast(below.threshold())) {
          yield new MatchingDecision.Potential(
              new PotentialMatch(
                  id,
                  subject.procurement().controlNumber(),
                  profile.id(),
                  below.score(),
                  ceiling,
                  below.reasons(),
                  now));
        }
        yield new MatchingDecision.NoMatch(
            id,
            "scored %d against a threshold of %d"
                .formatted(below.score().value(), below.threshold().value()));
      }
    };
  }
}
