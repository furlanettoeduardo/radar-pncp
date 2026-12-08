package io.github.furlanettoeduardo.radar.domain.matching;

import java.util.Objects;

/**
 * One line of a match breakdown: which rule spoke, what it said, and what that was worth.
 *
 * <p>The outcome is carried whole rather than flattened to a string, so a reader can tell a rule
 * that found nothing apart from one that could not run. Both score zero; only one of them is the
 * procurement failing a criterion.
 *
 * <p>Only a {@link RuleOutcome.Contributed} earns points, so only it may carry any: a line that
 * claimed thirty points for a rule that stayed silent would be a breakdown that does not add up. A
 * {@link RuleOutcome.Disqualified} is never a line at all, because it ends the evaluation before
 * there is a breakdown to be part of.
 */
public record MatchReason(RuleId rule, RuleOutcome outcome, int points) {

  public MatchReason {
    Objects.requireNonNull(rule, "a match reason must name a rule");
    Objects.requireNonNull(outcome, "a match reason must carry the rule outcome");
    if (outcome instanceof RuleOutcome.Disqualified) {
      throw new IllegalArgumentException(
          "a disqualification ends evaluation and is never a line of a breakdown: " + rule);
    }
    if (points < 0) {
      throw new IllegalArgumentException("a match reason cannot contribute negative points");
    }
    if (points > 0 && !(outcome instanceof RuleOutcome.Contributed)) {
      throw new IllegalArgumentException(
          "only a rule that fired earns points, but %s claimed %d for %s"
              .formatted(rule, points, outcome.getClass().getSimpleName()));
    }
  }

  public String reason() {
    return outcome.reason();
  }
}
