package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.persistence.MatchViews;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.feedback.Feedback;
import io.github.furlanettoeduardo.radar.domain.feedback.FeedbackId;
import io.github.furlanettoeduardo.radar.domain.feedback.Verdict;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.matching.RuleOutcome;
import io.github.furlanettoeduardo.radar.domain.matching.WeightingScheme;
import io.github.furlanettoeduardo.radar.domain.port.FeedbackRepository;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A profile's matches, best first, each with its breakdown, and the caller's verdict on them.
 *
 * <p>{@code provisional} is shown, as ADR 0006 said a later stage would: a provisional match is
 * waiting for a classification and its score can still rise, so a user who would dismiss it at 70
 * knows it may come back at 95.
 */
@RestController
public class MatchController {

  static final int MAX_LIMIT = 100;

  /** The scheme matching scores with: {@code ProcurementMatching} uses the standard one. */
  private static final WeightingScheme WEIGHTS = WeightingScheme.standard();

  /**
   * One line of a breakdown. {@code weight} is the most the rule can give, so a client can show "15
   * of 30" without keeping a copy of the weights that drifts from the scoring.
   */
  record Reason(String rule, String outcome, int points, int weight, String reason) {
    static Reason of(MatchReason reason) {
      String outcome =
          switch (reason.outcome()) {
            case RuleOutcome.Contributed ignored -> "CONTRIBUTED";
            case RuleOutcome.Silent ignored -> "SILENT";
            case RuleOutcome.Unavailable ignored -> "UNAVAILABLE";
            case RuleOutcome.Pending ignored -> "PENDING";
            case RuleOutcome.Disqualified ignored ->
                // MatchReason refuses one: a disqualification ends scoring before a breakdown.
                throw new IllegalStateException("a breakdown cannot hold a disqualification");
          };
      return new Reason(
          reason.rule().name(),
          outcome,
          reason.points(),
          WEIGHTS.weightOf(reason.rule()),
          reason.reason());
    }
  }

  record Notice(
      String controlNumber,
      String objectDescription,
      String state,
      BigDecimal estimatedValue,
      String modality,
      Instant proposalClosesAt) {}

  record MatchBody(
      UUID id,
      int score,
      int evidenceCoverage,
      boolean provisional,
      Instant evaluatedAt,
      List<Reason> reasons,
      Notice procurement,
      String feedback) {

    static MatchBody of(MatchViews.MatchView view) {
      MatchViews.Notice notice = view.procurement();
      return new MatchBody(
          view.id(),
          view.score(),
          view.evidenceCoverage(),
          view.provisional(),
          view.evaluatedAt(),
          view.reasons().stream().map(Reason::of).toList(),
          new Notice(
              notice.controlNumber(),
              notice.objectDescription(),
              notice.state(),
              notice.estimatedValue().orElse(null),
              notice.modality(),
              notice.proposalClosesAt()),
          view.feedback().orElse(null));
    }
  }

  record Meta(int limit, int offset, int total) {}

  record Matches(List<MatchBody> data, Meta meta) {}

  record VerdictBody(String verdict) {}

  record FeedbackBody(UUID id, String verdict, Instant givenAt) {}

  private final OwnedProfiles profiles;
  private final MatchViews views;
  private final MatchRepository matches;
  private final FeedbackRepository feedback;
  private final Clock clock;

  public MatchController(
      OwnedProfiles profiles,
      MatchViews views,
      MatchRepository matches,
      FeedbackRepository feedback,
      Clock clock) {
    this.profiles = profiles;
    this.views = views;
    this.matches = matches;
    this.feedback = feedback;
    this.clock = clock;
  }

  @GetMapping("/api/v1/profiles/{id}/matches")
  public Matches list(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "false") boolean includeClosed,
      HttpServletRequest request) {
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
    }
    if (offset < 0) {
      throw new IllegalArgumentException("offset cannot be negative");
    }
    profiles.get(id, Caller.of(request));
    MatchViews.Page page =
        views.forProfile(new SearchProfileId(id), includeClosed, clock.instant(), limit, offset);
    return new Matches(
        page.matches().stream().map(MatchBody::of).toList(), new Meta(limit, offset, page.total()));
  }

  /** Records what the caller thought of one of its matches. Every verdict is kept. */
  @PostMapping("/api/v1/matches/{id}/feedback")
  public ResponseEntity<FeedbackBody> judge(
      @PathVariable UUID id, @RequestBody VerdictBody body, HttpServletRequest request) {
    CompanyId caller = Caller.of(request);
    MatchId match = new MatchId(id);
    var found = matches.findById(match).orElseThrow(() -> new NotFoundException("match " + id));
    profiles.get(found.profile().value(), caller);
    Feedback given =
        new Feedback(new FeedbackId(UUID.randomUUID()), match, verdict(body), clock.instant());
    feedback.record(given);
    return ResponseEntity.status(201)
        .body(new FeedbackBody(given.id().value(), given.verdict().name(), given.givenAt()));
  }

  private static Verdict verdict(VerdictBody body) {
    if (body == null || body.verdict() == null) {
      throw new IllegalArgumentException("a verdict is required: RELEVANT or NOT_RELEVANT");
    }
    try {
      return Verdict.valueOf(body.verdict().strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw new IllegalArgumentException(
          "'" + body.verdict() + "' is not a verdict: RELEVANT or NOT_RELEVANT");
    }
  }
}
