package io.github.furlanettoeduardo.radar.domain.enrichment;

import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * What a language model concluded about one procurement.
 *
 * <p>Its own aggregate, referencing the procurement by identity rather than living inside it: a
 * different process writes it, at a different time, it can fail, and it can be produced again later
 * without the procurement changing at all.
 */
public record Enrichment(
    EnrichmentId id,
    PncpControlNumber procurement,
    ProcurementSegment segment,
    Confidence confidence,
    Instant generatedAt) {

  public Enrichment {
    Objects.requireNonNull(id, "an enrichment must have an id");
    Objects.requireNonNull(procurement, "an enrichment must belong to a procurement");
    Objects.requireNonNull(segment, "an enrichment must carry a segment");
    Objects.requireNonNull(confidence, "an enrichment must carry a confidence");
    Objects.requireNonNull(generatedAt, "an enrichment must record when it was generated");
  }

  /**
   * Applies a classification of a text to one procurement with that text.
   *
   * <p>The id is derived from the procurement and the key, so reading the same pair twice gives the
   * same enrichment instead of two that merely agree, and two procurements sharing a text share an
   * answer without sharing an identity.
   */
  public static Enrichment of(
      PncpControlNumber procurement, EnrichmentKey key, Classification classification) {
    Objects.requireNonNull(procurement, "an enrichment must belong to a procurement");
    Objects.requireNonNull(key, "an enrichment must name the key it was read under");
    Objects.requireNonNull(classification, "an enrichment must carry a classification");
    String name = procurement.value() + '|' + key.textHash() + '|' + key.promptVersion();
    return new Enrichment(
        new EnrichmentId(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8))),
        procurement,
        classification.segment(),
        classification.confidence(),
        classification.generatedAt());
  }
}
