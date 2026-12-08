package io.github.furlanettoeduardo.radar.domain.enrichment;

import java.time.Instant;
import java.util.Objects;

/**
 * What a model concluded about one text, before it is applied to any procurement.
 *
 * <p>Separate from {@link Enrichment} because one text can belong to several procurements, and the
 * answer is a property of the text. The model is recorded so that a bad batch can be traced to the
 * model that produced it, and re-done, without guessing.
 */
public record Classification(
    ProcurementSegment segment, Confidence confidence, String model, Instant generatedAt) {

  public Classification {
    Objects.requireNonNull(segment, "a classification must name a segment");
    Objects.requireNonNull(confidence, "a classification must carry a confidence");
    Objects.requireNonNull(model, "a classification must name the model that produced it");
    Objects.requireNonNull(generatedAt, "a classification must record when it was produced");
    if (model.isBlank()) {
      throw new IllegalArgumentException("a classification must name the model that produced it");
    }
  }
}
