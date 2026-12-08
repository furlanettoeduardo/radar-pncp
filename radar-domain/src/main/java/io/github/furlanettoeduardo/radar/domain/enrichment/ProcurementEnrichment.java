package io.github.furlanettoeduardo.radar.domain.enrichment;

import io.github.furlanettoeduardo.radar.domain.port.EnrichmentBudget;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentProvider;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import java.time.Instant;
import java.util.Objects;

/**
 * Decides whether a procurement is worth a model call, and what to keep from the answer.
 *
 * <p>Model calls are the main variable cost of this system, so the order below is the point of it.
 * A text already answered is reused, a text already refused is not asked again, and only then is
 * the budget consulted, so neither a cache hit nor a remembered refusal ever spends it. A call that
 * was attempted is spent whatever comes back, because the provider bills an overloaded answer as
 * readily as a good one, and a ceiling that only counted successes would not be one.
 *
 * <p>An outage keeps nothing. It is information about the provider, not about the text. An unusable
 * answer is counted against the text, and becomes a decline only once it has happened {@link
 * #MAX_FAILED_ATTEMPTS} times, so that a misconfiguration corrected within a run or two blacklists
 * nothing while a text that genuinely cannot be answered stops costing money.
 *
 * <p>A text longer than {@link #MAX_TEXT_LENGTH} is declined before it is sent. The ceiling bounds
 * the number of calls, and this bounds what one call can cost: the text is third party input, and
 * the model's price is per token.
 */
public final class ProcurementEnrichment {

  /**
   * Characters, about fifteen times the longest object description in the recorded PNCP samples
   * (525). Long enough for any real notice, short enough that one call costs cents at most.
   */
  public static final int MAX_TEXT_LENGTH = 8_000;

  /** Unusable answers a text may produce before it is declined for good. */
  public static final int MAX_FAILED_ATTEMPTS = 3;

  private final EnrichmentRepository repository;
  private final EnrichmentProvider provider;
  private final EnrichmentBudget budget;

  public ProcurementEnrichment(
      EnrichmentRepository repository, EnrichmentProvider provider, EnrichmentBudget budget) {
    this.repository =
        Objects.requireNonNull(repository, "enrichment needs somewhere to keep answers");
    this.provider = Objects.requireNonNull(provider, "enrichment needs somebody to ask");
    this.budget = Objects.requireNonNull(budget, "enrichment needs a ceiling on what it spends");
  }

  public EnrichmentResult enrich(Procurement procurement, Instant now) {
    Objects.requireNonNull(procurement, "there is nothing to enrich");
    Objects.requireNonNull(now, "enrichment needs to know when it is");

    EnrichmentKey key = EnrichmentKey.of(procurement.objectDescription(), provider.promptVersion());

    var known = repository.find(key);
    if (known.isPresent()) {
      return new EnrichmentResult.CacheHit(
          Enrichment.of(procurement.controlNumber(), key, known.get()));
    }
    if (repository.isDeclined(key)) {
      return new EnrichmentResult.AlreadyDeclined(key);
    }
    if (procurement.objectDescription().length() > MAX_TEXT_LENGTH) {
      String reason = "the text is longer than " + MAX_TEXT_LENGTH + " characters";
      repository.recordDecline(key, reason, now);
      return new EnrichmentResult.Declined(key, reason);
    }
    if (!budget.tryAcquire(now)) {
      return new EnrichmentResult.BudgetSpent();
    }

    return switch (provider.classify(procurement.objectDescription())) {
      case EnrichmentOutcome.Classified(Classification classification) -> {
        repository.save(key, classification);
        yield new EnrichmentResult.Classified(
            Enrichment.of(procurement.controlNumber(), key, classification));
      }
      case EnrichmentOutcome.Declined(String reason) -> {
        repository.recordDecline(key, reason, now);
        yield new EnrichmentResult.Declined(key, reason);
      }
      case EnrichmentOutcome.Failed(String reason) -> {
        int attempts = repository.recordFailure(key, reason, now);
        if (attempts >= MAX_FAILED_ATTEMPTS) {
          String lastReason = "unusable " + attempts + " times, last: " + reason;
          repository.recordDecline(key, lastReason, now);
          yield new EnrichmentResult.Declined(key, lastReason);
        }
        yield new EnrichmentResult.Failed(key, reason, attempts);
      }
      case EnrichmentOutcome.Unavailable(String reason) -> new EnrichmentResult.Unavailable(reason);
    };
  }
}
