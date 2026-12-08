package io.github.furlanettoeduardo.radar.domain.enrichment;

import java.util.Objects;

/**
 * What a provider made of one text.
 *
 * <p>Four outcomes rather than an optional, because the ways of not getting an answer call for
 * different reactions:
 *
 * <ul>
 *   <li>A {@link Declined} text was refused by the model. Asking again would pay for the same
 *       refusal, so it is remembered at once.
 *   <li>A {@link Failed} answer was unusable: cut off by the token limit, outside the schema or the
 *       range, or a request the API rejected. That may be the text, or it may be this service's own
 *       configuration, and one occurrence cannot tell which. It is counted against the text, which
 *       is declined only after it has failed {@code ProcurementEnrichment.MAX_FAILED_ATTEMPTS}
 *       times, so a misconfiguration fixed within the hour blacklists nothing.
 *   <li>An {@link Unavailable} provider said nothing about the text at all: it is tried again once
 *       the provider is back, and the run that met the outage stops rather than spending the rest
 *       of its budget on the same wall.
 * </ul>
 */
public sealed interface EnrichmentOutcome {

  /** The model answered inside the vocabulary. */
  record Classified(Classification classification) implements EnrichmentOutcome {

    public Classified {
      Objects.requireNonNull(classification, "a classified outcome must carry the classification");
    }
  }

  /** The model looked at this text and gave no usable answer. Final for this text and prompt. */
  record Declined(String reason) implements EnrichmentOutcome {

    public Declined {
      requireReason(reason);
    }
  }

  /** The model answered, but nothing usable came back. Counted against the text, not remembered. */
  record Failed(String reason) implements EnrichmentOutcome {

    public Failed {
      requireReason(reason);
    }
  }

  /** The provider could not be asked: rate limited, overloaded, unreachable, misconfigured. */
  record Unavailable(String reason) implements EnrichmentOutcome {

    public Unavailable {
      requireReason(reason);
    }
  }

  private static void requireReason(String reason) {
    Objects.requireNonNull(reason, "an outcome without an answer must say why");
    if (reason.isBlank()) {
      throw new IllegalArgumentException("an outcome without an answer must say why");
    }
  }
}
