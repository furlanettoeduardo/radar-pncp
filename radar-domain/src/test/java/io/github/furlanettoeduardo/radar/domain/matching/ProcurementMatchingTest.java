package io.github.furlanettoeduardo.radar.domain.matching;

import static io.github.furlanettoeduardo.radar.domain.EnrichmentBuilder.anEnrichment;
import static io.github.furlanettoeduardo.radar.domain.ProcurementBuilder.aProcurement;
import static io.github.furlanettoeduardo.radar.domain.SearchProfileBuilder.aProfile;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What becomes of one procurement and profile pair: a match to show, a potential match worth an
 * enrichment call, or nothing to keep.
 *
 * <p>The potential case is what makes enrichment targeted, as ADR 0006 intended: a pair below the
 * threshold that enrichment could still lift is worth a model call, and one it could not lift is
 * not. Everything else is decided by the scoring engine, which is tested on its own.
 */
class ProcurementMatchingTest {

  private static final Instant NOW = Instant.parse("2026-09-22T12:00:00Z");
  private static final Instant OPEN = NOW.plus(Duration.ofDays(21));

  private final ProcurementMatching matching = ProcurementMatching.standard();

  private static Procurement computers() {
    return aProcurement()
        .describing("Aquisicao de computadores")
        .in(BrazilianState.SP)
        .worth("50000")
        .closingAt(OPEN)
        .build();
  }

  private static SearchProfile itProfile(int threshold) {
    return aProfile()
        .withKeywords("computadores")
        .withCnaes("6201-5/01")
        .in(BrazilianState.SP)
        .worthBetween("10000", "100000")
        .scoringAtLeast(threshold)
        .build();
  }

  @Test
  @DisplayName("a pair at or over the threshold is a match")
  void aPairOverTheThresholdIsAMatch() {
    MatchingDecision decision =
        matching.decide(ScoringSubject.unenriched(computers()), itProfile(50), NOW);

    assertThat(decision).isInstanceOf(MatchingDecision.Matched.class);
  }

  @Test
  @DisplayName("a pair below the threshold that enrichment could lift is a potential match")
  void aLiftablePairIsAPotentialMatch() {
    // Keyword, value, state and deadline score 70; the pending segment could add 30.
    MatchingDecision decision =
        matching.decide(ScoringSubject.unenriched(computers()), itProfile(80), NOW);

    assertThat(decision)
        .isInstanceOfSatisfying(
            MatchingDecision.Potential.class,
            potential -> {
              assertThat(potential.match().score()).isEqualTo(Score.of(70));
              assertThat(potential.match().ceiling()).isEqualTo(Score.of(100));
            });
  }

  @Test
  @DisplayName("a pair enrichment could not lift over the threshold is nothing to keep")
  void anUnliftablePairIsNotKept() {
    Procurement noKeyword =
        aProcurement()
            .describing("Aquisicao de material de limpeza")
            .in(BrazilianState.SP)
            .worth("50000")
            .closingAt(OPEN)
            .build();

    // Value, state and deadline score 40; even a full segment makes 70, short of 80.
    MatchingDecision decision =
        matching.decide(ScoringSubject.unenriched(noKeyword), itProfile(80), NOW);

    assertThat(decision).isInstanceOf(MatchingDecision.NoMatch.class);
  }

  @Test
  @DisplayName("a fully evaluated pair below the threshold is nothing to keep: no call can lift it")
  void aFinalNearMissIsNotKept() {
    ScoringSubject enriched =
        ScoringSubject.enriched(
            computers(),
            anEnrichment().forSegment(ProcurementSegment.FURNITURE).confident(0.9).build());

    assertThat(matching.decide(enriched, itProfile(80), NOW))
        .isInstanceOf(MatchingDecision.NoMatch.class);
  }

  @Test
  @DisplayName("a closed procurement is nothing to keep")
  void aClosedProcurementIsNotKept() {
    Procurement closed =
        aProcurement()
            .describing("Aquisicao de computadores")
            .closingAt(NOW.minus(Duration.ofDays(1)))
            .build();

    assertThat(matching.decide(ScoringSubject.unenriched(closed), itProfile(50), NOW))
        .isInstanceOf(MatchingDecision.NoMatch.class);
  }

  @Test
  @DisplayName("nothing to keep names the pair, so a match it replaces can be removed")
  void nothingToKeepNamesThePair() {
    SearchProfile profile = itProfile(50);
    Procurement closed = aProcurement().closingAt(NOW.minus(Duration.ofDays(1))).build();

    MatchingDecision decision = matching.decide(ScoringSubject.unenriched(closed), profile, NOW);

    assertThat(((MatchingDecision.NoMatch) decision).id())
        .isEqualTo(MatchId.of(closed.controlNumber(), profile.id()));
  }
}
