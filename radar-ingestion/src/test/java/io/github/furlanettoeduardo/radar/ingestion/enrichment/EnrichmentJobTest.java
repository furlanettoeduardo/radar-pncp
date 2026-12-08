package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import static io.github.furlanettoeduardo.radar.domain.ProcurementBuilder.aProcurement;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.enrichment.Classification;
import io.github.furlanettoeduardo.radar.domain.enrichment.Confidence;
import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentOutcome;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementEnrichment;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementSegment;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentProvider;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryEnrichmentBudget;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryEnrichmentRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * One enrichment run: what it works on, when it stops, and what it reports.
 *
 * <p>A run stops at the first sign that carrying on would be wasted: an outage, which the next text
 * would meet too, or a spent budget, which the next text would find spent. A decline is about one
 * text and the run moves on.
 */
class EnrichmentJobTest {

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final Classification IT =
      new Classification(ProcurementSegment.IT_SERVICES, Confidence.of(0.9), "test-model", NOW);

  private final InMemoryEnrichmentRepository repository = new InMemoryEnrichmentRepository();
  private final ScriptedProvider provider = new ScriptedProvider();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final List<Procurement> pending = new ArrayList<>();
  private int asked;

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  private EnrichmentJob job(int budget) {
    EnrichmentCandidates candidates =
        (now, version, limit) -> {
          asked = limit;
          return pending.stream().limit(limit).toList();
        };
    return new EnrichmentJob(
        candidates,
        new ProcurementEnrichment(repository, provider, new InMemoryEnrichmentBudget(budget)),
        provider.promptVersion(),
        20,
        Clock.fixed(NOW, ZoneOffset.UTC),
        meters);
  }

  private void pending(String... texts) {
    for (int i = 0; i < texts.length; i++) {
      pending.add(
          aProcurement()
              .identifiedBy("44935278000126-1-%06d/2026".formatted(i + 1))
              .describing(texts[i])
              .build());
    }
  }

  private double outcomes(String outcome) {
    var counter = meters.find("radar.enrichment.outcome").tag("outcome", outcome).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName("every pending procurement is classified, and the run says so")
  void everyPendingProcurementIsClassified() {
    pending("Aquisicao de computadores", "Contratacao de software");
    provider.script(new EnrichmentOutcome.Classified(IT), new EnrichmentOutcome.Classified(IT));

    EnrichmentReport report = job(10).run();

    assertThat(report.classified()).isEqualTo(2);
    assertThat(report.stoppedBecause()).isEmpty();
    assertThat(outcomes("classified")).isEqualTo(2);
  }

  @Test
  @DisplayName("asks for no more candidates than one batch")
  void asksForOneBatch() {
    job(10).run();

    assertThat(asked).isEqualTo(20);
  }

  @Test
  @DisplayName("a decline is about one text, so the run moves on to the next")
  void aDeclineDoesNotStopTheRun() {
    pending("texto ilegivel", "Aquisicao de computadores");
    provider.script(
        new EnrichmentOutcome.Declined("unusable"), new EnrichmentOutcome.Classified(IT));

    EnrichmentReport report = job(10).run();

    assertThat(report.declined()).isEqualTo(1);
    assertThat(report.classified()).isEqualTo(1);
  }

  @Test
  @DisplayName("an unusable answer is about one text, so the run moves on")
  void aFailureDoesNotStopTheRun() {
    pending("Aquisicao de computadores", "Contratacao de software");
    provider.script(new EnrichmentOutcome.Failed("cut off"), new EnrichmentOutcome.Classified(IT));

    EnrichmentReport report = job(10).run();

    assertThat(report.failed()).isEqualTo(1);
    assertThat(report.classified()).isEqualTo(1);
    assertThat(outcomes("failed")).isEqualTo(1);
  }

  @Test
  @DisplayName("three unusable answers in a row look systemic, so the run stops")
  void threeFailuresInARowStopTheRun() {
    pending("a", "b", "c", "d");
    provider.script(
        new EnrichmentOutcome.Failed("cut off"),
        new EnrichmentOutcome.Failed("cut off"),
        new EnrichmentOutcome.Failed("cut off"),
        new EnrichmentOutcome.Classified(IT));

    EnrichmentReport report = job(10).run();

    assertThat(provider.calls()).isEqualTo(3);
    assertThat(report.stoppedBecause()).hasValueSatisfying(r -> assertThat(r).contains("in a row"));
  }

  @Test
  @DisplayName("a transaction that cannot start ends the run quietly too")
  void aTransactionFailureEndsTheRun() {
    pending("Aquisicao de computadores");
    EnrichmentJob job =
        new EnrichmentJob(
            (now, version, limit) -> pending,
            new ProcurementEnrichment(
                repository,
                provider,
                now -> {
                  throw new CannotCreateTransactionException("connection refused");
                }),
            1,
            20,
            Clock.fixed(NOW, ZoneOffset.UTC),
            meters);

    EnrichmentReport report = job.run();

    assertThat(report.stoppedBecause()).hasValueSatisfying(r -> assertThat(r).contains("failed"));
  }

  @Test
  @DisplayName("an outage stops the run, because the next text would meet it too")
  void anOutageStopsTheRun() {
    pending("Aquisicao de computadores", "Contratacao de software");
    provider.script(new EnrichmentOutcome.Unavailable("overloaded"));

    EnrichmentReport report = job(10).run();

    assertThat(provider.calls()).isEqualTo(1);
    assertThat(report.stoppedBecause())
        .hasValueSatisfying(r -> assertThat(r).contains("overloaded"));
    assertThat(outcomes("unavailable")).isEqualTo(1);
  }

  @Test
  @DisplayName("a spent budget stops the run without a call")
  void aSpentBudgetStopsTheRun() {
    pending("Aquisicao de computadores", "Contratacao de software");
    provider.script(new EnrichmentOutcome.Classified(IT));

    EnrichmentReport report = job(1).run();

    assertThat(provider.calls()).isEqualTo(1);
    assertThat(report.classified()).isEqualTo(1);
    assertThat(report.stoppedBecause()).hasValueSatisfying(r -> assertThat(r).contains("budget"));
    assertThat(outcomes("budget_spent")).isEqualTo(1);
  }

  @Test
  @DisplayName("a second procurement with a text already answered is free")
  void aRepeatedTextIsACacheHit() {
    pending("Aquisicao de computadores", "Aquisicao de computadores");
    provider.script(new EnrichmentOutcome.Classified(IT));

    EnrichmentReport report = job(10).run();

    assertThat(report.cacheHits()).isEqualTo(1);
    assertThat(provider.calls()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "a database failure ends the run quietly for the scheduler, and loudly in the report")
  void aDatabaseFailureEndsTheRun() {
    EnrichmentJob job =
        new EnrichmentJob(
            (now, version, limit) -> {
              throw new DataAccessResourceFailureException("connection refused");
            },
            new ProcurementEnrichment(repository, provider, new InMemoryEnrichmentBudget(10)),
            1,
            20,
            Clock.fixed(NOW, ZoneOffset.UTC),
            meters);

    EnrichmentReport report = job.run();

    assertThat(report.stoppedBecause()).hasValueSatisfying(r -> assertThat(r).contains("failed"));
  }

  @Test
  @DisplayName("an interrupt stops the run before the next call")
  void anInterruptStopsTheRun() {
    pending("Aquisicao de computadores", "Contratacao de software");
    provider.script(new EnrichmentOutcome.Classified(IT), new EnrichmentOutcome.Classified(IT));
    provider.interruptAfterFirstCall();

    EnrichmentReport report = job(10).run();

    assertThat(provider.calls()).isEqualTo(1);
    assertThat(report.stoppedBecause())
        .hasValueSatisfying(r -> assertThat(r).contains("interrupt"));
  }

  private static final class ScriptedProvider implements EnrichmentProvider {

    private final Deque<EnrichmentOutcome> script = new ArrayDeque<>();
    private int calls;
    private boolean interruptAfterFirst;

    void script(EnrichmentOutcome... outcomes) {
      script.addAll(List.of(outcomes));
    }

    void interruptAfterFirstCall() {
      interruptAfterFirst = true;
    }

    int calls() {
      return calls;
    }

    @Override
    public int promptVersion() {
      return 1;
    }

    @Override
    public EnrichmentOutcome classify(String objectDescription) {
      calls++;
      if (interruptAfterFirst) {
        Thread.currentThread().interrupt();
      }
      EnrichmentOutcome next = script.pollFirst();
      return next == null ? new EnrichmentOutcome.Unavailable("nothing scripted") : next;
    }
  }
}
