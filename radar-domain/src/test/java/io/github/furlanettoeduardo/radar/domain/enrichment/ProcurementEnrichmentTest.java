package io.github.furlanettoeduardo.radar.domain.enrichment;

import static io.github.furlanettoeduardo.radar.domain.ProcurementBuilder.aProcurement;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.port.EnrichmentProvider;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryEnrichmentBudget;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryEnrichmentRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Deciding whether a procurement is worth a model call, and what to keep from the answer.
 *
 * <p>Model calls are the main variable cost of this system, so every row below is about not paying
 * twice for one answer, and not paying at all for a question that has already been refused.
 */
class ProcurementEnrichmentTest {

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final String TEXT = "Contratacao de servicos de desenvolvimento de software";
  private static final Classification IT =
      new Classification(ProcurementSegment.IT_SERVICES, Confidence.of(0.92), "test-model", NOW);

  private final InMemoryEnrichmentRepository repository = new InMemoryEnrichmentRepository();
  private final InMemoryEnrichmentBudget budget = new InMemoryEnrichmentBudget(10);
  private final ScriptedProvider provider = new ScriptedProvider(1);
  private final ProcurementEnrichment enrichment =
      new ProcurementEnrichment(repository, provider, budget);

  private final Procurement procurement = aProcurement().describing(TEXT).build();

  @Test
  @DisplayName("a text nobody has classified is sent once, and the answer is kept")
  void anUnknownTextIsClassifiedAndKept() {
    provider.answer(new EnrichmentOutcome.Classified(IT));

    EnrichmentResult result = enrichment.enrich(procurement, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.Classified.class);
    assertThat(((EnrichmentResult.Classified) result).enrichment().segment())
        .isEqualTo(ProcurementSegment.IT_SERVICES);
    assertThat(provider.texts()).containsExactly(TEXT);
    assertThat(repository.find(EnrichmentKey.of(TEXT, 1))).contains(IT);
    assertThat(budget.spent()).isEqualTo(1);
  }

  @Test
  @DisplayName("a text already classified is not sent again, and costs no budget")
  void aClassifiedTextIsReused() {
    repository.save(EnrichmentKey.of(TEXT, 1), IT);

    EnrichmentResult result = enrichment.enrich(procurement, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.CacheHit.class);
    assertThat(((EnrichmentResult.CacheHit) result).enrichment().procurement())
        .isEqualTo(procurement.controlNumber());
    assertThat(provider.texts()).isEmpty();
    assertThat(budget.spent()).isZero();
  }

  @Test
  @DisplayName("two procurements with the same text cost one call between them")
  void twoProcurementsWithOneTextCostOneCall() {
    provider.answer(new EnrichmentOutcome.Classified(IT));
    enrichment.enrich(procurement, NOW);

    EnrichmentResult second =
        enrichment.enrich(
            aProcurement().identifiedBy("44935278000126-1-000999/2025").describing(TEXT).build(),
            NOW);

    assertThat(second).isInstanceOf(EnrichmentResult.CacheHit.class);
    assertThat(provider.texts()).hasSize(1);
  }

  @Test
  @DisplayName("a decline is remembered, so the same text is never paid for twice")
  void aDeclineIsRemembered() {
    provider.answer(new EnrichmentOutcome.Declined("the answer named no known segment"));

    EnrichmentResult first = enrichment.enrich(procurement, NOW);
    EnrichmentResult second = enrichment.enrich(procurement, NOW);

    assertThat(first).isInstanceOf(EnrichmentResult.Declined.class);
    assertThat(second).isInstanceOf(EnrichmentResult.AlreadyDeclined.class);
    assertThat(provider.texts()).hasSize(1);
    assertThat(budget.spent()).isEqualTo(1);
  }

  @Test
  @DisplayName("an outage keeps nothing, so the text is tried again once the provider is back")
  void anOutageKeepsNothing() {
    provider.answer(new EnrichmentOutcome.Unavailable("rate limited"));

    EnrichmentResult result = enrichment.enrich(procurement, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.Unavailable.class);
    assertThat(repository.find(EnrichmentKey.of(TEXT, 1))).isEmpty();
    assertThat(repository.isDeclined(EnrichmentKey.of(TEXT, 1))).isFalse();
  }

  @Test
  @DisplayName("a call that was attempted is spent, whatever came back")
  void anAttemptedCallIsSpent() {
    provider.answer(new EnrichmentOutcome.Unavailable("overloaded"));

    enrichment.enrich(procurement, NOW);

    assertThat(budget.spent()).isEqualTo(1);
  }

  @Test
  @DisplayName("with the budget spent no call is made, and nothing is recorded")
  void aSpentBudgetMakesNoCall() {
    InMemoryEnrichmentBudget empty = new InMemoryEnrichmentBudget(0);
    ProcurementEnrichment broke = new ProcurementEnrichment(repository, provider, empty);

    EnrichmentResult result = broke.enrich(procurement, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.BudgetSpent.class);
    assertThat(provider.texts()).isEmpty();
  }

  @Test
  @DisplayName("a classification under an older prompt is not reused")
  void anOlderPromptIsNotReused() {
    repository.save(EnrichmentKey.of(TEXT, 1), IT);
    ScriptedProvider newer = new ScriptedProvider(2);
    newer.answer(new EnrichmentOutcome.Classified(IT));

    EnrichmentResult result =
        new ProcurementEnrichment(repository, newer, budget).enrich(procurement, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.Classified.class);
    assertThat(newer.texts()).hasSize(1);
  }

  @Test
  @DisplayName("an unusable answer is not remembered the first time, so the text is asked again")
  void aFailureIsNotRememberedAtFirst() {
    provider.answer(new EnrichmentOutcome.Failed("the answer was cut off"));

    EnrichmentResult result = enrichment.enrich(procurement, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.Failed.class);
    assertThat(((EnrichmentResult.Failed) result).attempts()).isEqualTo(1);
    assertThat(repository.isDeclined(EnrichmentKey.of(TEXT, 1))).isFalse();
  }

  @Test
  @DisplayName("a text that fails three times is declined for good, so it cannot spend forever")
  void aTextThatKeepsFailingIsDeclined() {
    provider.answer(new EnrichmentOutcome.Failed("the answer was cut off"));

    enrichment.enrich(procurement, NOW);
    enrichment.enrich(procurement, NOW);
    EnrichmentResult third = enrichment.enrich(procurement, NOW);

    assertThat(third).isInstanceOf(EnrichmentResult.Declined.class);
    assertThat(repository.isDeclined(EnrichmentKey.of(TEXT, 1))).isTrue();
    assertThat(enrichment.enrich(procurement, NOW))
        .isInstanceOf(EnrichmentResult.AlreadyDeclined.class);
    assertThat(provider.texts()).hasSize(3);
  }

  @Test
  @DisplayName("a text too long to be worth a call is declined before it costs anything")
  void anOversizedTextIsDeclinedForFree() {
    Procurement huge =
        aProcurement().describing("a".repeat(ProcurementEnrichment.MAX_TEXT_LENGTH + 1)).build();

    EnrichmentResult result = enrichment.enrich(huge, NOW);

    assertThat(result).isInstanceOf(EnrichmentResult.Declined.class);
    assertThat(provider.texts()).isEmpty();
    assertThat(budget.spent()).isZero();
  }

  @Test
  @DisplayName("a text at the limit is still sent")
  void aTextAtTheLimitIsSent() {
    provider.answer(new EnrichmentOutcome.Classified(IT));
    Procurement atLimit =
        aProcurement().describing("a".repeat(ProcurementEnrichment.MAX_TEXT_LENGTH)).build();

    assertThat(enrichment.enrich(atLimit, NOW)).isInstanceOf(EnrichmentResult.Classified.class);
  }

  /** Answers whatever it was told to, and remembers every text it was asked about. */
  private static final class ScriptedProvider implements EnrichmentProvider {

    private final int promptVersion;
    private final List<String> texts = new ArrayList<>();
    private EnrichmentOutcome next = new EnrichmentOutcome.Unavailable("nothing scripted");

    ScriptedProvider(int promptVersion) {
      this.promptVersion = promptVersion;
    }

    void answer(EnrichmentOutcome outcome) {
      this.next = outcome;
    }

    List<String> texts() {
      return texts;
    }

    @Override
    public int promptVersion() {
      return promptVersion;
    }

    @Override
    public EnrichmentOutcome classify(String objectDescription) {
      texts.add(objectDescription);
      return next;
    }
  }
}
