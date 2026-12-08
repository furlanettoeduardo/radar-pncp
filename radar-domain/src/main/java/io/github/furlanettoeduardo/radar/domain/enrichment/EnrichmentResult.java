package io.github.furlanettoeduardo.radar.domain.enrichment;

import java.util.Objects;

/**
 * What became of one procurement on an enrichment run, as {@link ProcurementEnrichment} decided it.
 *
 * <p>Each case is counted separately, because they cost differently and mean different things: a
 * cache hit is free, a classification and a decline were paid for, an outage was paid for and
 * bought nothing, and a spent budget is the ceiling doing its job.
 */
public sealed interface EnrichmentResult {

  /** The text was classified before, for this or another procurement. No call was made. */
  record CacheHit(Enrichment enrichment) implements EnrichmentResult {

    public CacheHit {
      Objects.requireNonNull(enrichment, "a cache hit must carry the enrichment");
    }
  }

  /** The text was sent and classified, and the answer kept. */
  record Classified(Enrichment enrichment) implements EnrichmentResult {

    public Classified {
      Objects.requireNonNull(enrichment, "a classified result must carry the enrichment");
    }
  }

  /** The text was sent, the model gave no usable answer, and that is now remembered. */
  record Declined(EnrichmentKey key, String reason) implements EnrichmentResult {

    public Declined {
      Objects.requireNonNull(key, "a declined result must name the key");
      Objects.requireNonNull(reason, "a declined result must say why");
    }
  }

  /** The answer was unusable, this time. Counted; the text is tried again on a later run. */
  record Failed(EnrichmentKey key, String reason, int attempts) implements EnrichmentResult {

    public Failed {
      Objects.requireNonNull(key, "a failed result must name the key");
      Objects.requireNonNull(reason, "a failed result must say why");
    }
  }

  /** The text was declined on an earlier run. No call was made. */
  record AlreadyDeclined(EnrichmentKey key) implements EnrichmentResult {

    public AlreadyDeclined {
      Objects.requireNonNull(key, "an already declined result must name the key");
    }
  }

  /** The provider could not be asked. Nothing was kept, and the text will be tried again. */
  record Unavailable(String reason) implements EnrichmentResult {

    public Unavailable {
      Objects.requireNonNull(reason, "an unavailable result must say why");
    }
  }

  /** The budget allowed no more calls. No call was made. */
  record BudgetSpent() implements EnrichmentResult {}
}
