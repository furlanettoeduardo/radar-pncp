package io.github.furlanettoeduardo.radar.domain.enrichment;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * An enrichment is a classification applied to one procurement. Its identity is derived, so that
 * reading the same pair twice is the same enrichment rather than two that happen to agree.
 */
class EnrichmentTest {

  private static final PncpControlNumber FIRST =
      new PncpControlNumber("44935278000126-1-000343/2025");
  private static final PncpControlNumber SECOND =
      new PncpControlNumber("44935278000126-1-000344/2025");
  private static final EnrichmentKey KEY = EnrichmentKey.of("Aquisicao de brinquedos", 1);
  private static final Classification CLASSIFIED =
      new Classification(
          ProcurementSegment.EDUCATION_AND_TEACHING_MATERIALS,
          Confidence.of(0.8),
          "openai/gpt-oss-20b",
          Instant.parse("2026-12-08T12:00:00Z"));

  @Test
  @DisplayName("the same procurement and key give the same enrichment")
  void theSamePairIsTheSameEnrichment() {
    assertThat(Enrichment.of(FIRST, KEY, CLASSIFIED))
        .isEqualTo(Enrichment.of(FIRST, KEY, CLASSIFIED));
  }

  @Test
  @DisplayName("two procurements sharing a text share a classification but not an identity")
  void twoProcurementsDoNotShareAnIdentity() {
    Enrichment first = Enrichment.of(FIRST, KEY, CLASSIFIED);
    Enrichment second = Enrichment.of(SECOND, KEY, CLASSIFIED);

    assertThat(first.id()).isNotEqualTo(second.id());
    assertThat(first.segment()).isEqualTo(second.segment());
  }

  @Test
  @DisplayName("an enrichment carries the classification's segment, confidence and time")
  void anEnrichmentCarriesTheClassification() {
    Enrichment enrichment = Enrichment.of(FIRST, KEY, CLASSIFIED);

    assertThat(enrichment.procurement()).isEqualTo(FIRST);
    assertThat(enrichment.segment()).isEqualTo(ProcurementSegment.EDUCATION_AND_TEACHING_MATERIALS);
    assertThat(enrichment.confidence()).isEqualTo(Confidence.of(0.8));
    assertThat(enrichment.generatedAt()).isEqualTo(CLASSIFIED.generatedAt());
  }
}
