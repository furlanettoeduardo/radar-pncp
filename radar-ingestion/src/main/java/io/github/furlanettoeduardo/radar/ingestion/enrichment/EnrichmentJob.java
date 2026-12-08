package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import io.github.furlanettoeduardo.radar.domain.enrichment.EnrichmentResult;
import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementEnrichment;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/**
 * One enrichment run: picks a batch of procurements still worth a model call and enriches them.
 *
 * <p>Runs on a schedule, reading from PostgreSQL, rather than inside the SQS consumer. The consumer
 * must stay a database round trip, because its visibility timeout and backoff are sized for one
 * (ADR 0012, ADR 0013). A model call is seconds, can be rate limited for minutes, and an outage of
 * the provider would otherwise walk every message to the dead letter queue. Here an outage costs
 * nothing: the procurements stay pending and the next run picks them up. See ADR 0016.
 *
 * <p>The run stops early on an outage, which the next text would meet too, and on a spent budget,
 * which the next text would find spent, and after three unusable answers in a row, which look
 * systemic. A decline or a single unusable answer is about one text and the run moves on. A
 * database failure, including a transaction that cannot start, stops the run without throwing,
 * because the scheduler has nothing better to do with it than log it, and the report already says
 * it happened.
 */
public final class EnrichmentJob {

  private static final Logger LOG = LoggerFactory.getLogger(EnrichmentJob.class);

  /**
   * Unusable answers in a row after which the run stops. One is about a text; three in a row is
   * more likely this service's configuration, and spending the rest of the batch on it would only
   * move every text closer to a decline it does not deserve.
   */
  static final int MAX_FAILURES_IN_A_ROW = 3;

  private final EnrichmentCandidates candidates;
  private final ProcurementEnrichment enrichment;
  private final int promptVersion;
  private final int batchSize;
  private final Clock clock;
  private final MeterRegistry meters;

  public EnrichmentJob(
      EnrichmentCandidates candidates,
      ProcurementEnrichment enrichment,
      int promptVersion,
      int batchSize,
      Clock clock,
      MeterRegistry meters) {
    this.candidates = Objects.requireNonNull(candidates, "a job needs somewhere to find work");
    this.enrichment = Objects.requireNonNull(enrichment, "a job needs the enrichment decision");
    this.promptVersion = promptVersion;
    this.batchSize = batchSize;
    this.clock = Objects.requireNonNull(clock, "a job needs a clock");
    this.meters = Objects.requireNonNull(meters, "a job needs somewhere to count outcomes");
  }

  public EnrichmentReport run() {
    Tally tally = new Tally();
    List<Procurement> batch;
    try {
      batch = candidates.pending(clock.instant(), promptVersion, batchSize);
    } catch (DataAccessException | TransactionException failure) {
      LOG.error("enrichment could not read its candidates: {}", failure.toString());
      return tally.stopped("reading candidates failed");
    }

    for (Procurement procurement : batch) {
      if (Thread.currentThread().isInterrupted()) {
        return tally.stopped("interrupted");
      }
      tally.considered++;
      EnrichmentResult result;
      try {
        result = enrichment.enrich(procurement, clock.instant());
      } catch (DataAccessException | TransactionException failure) {
        LOG.error(
            "enrichment of {} failed to read or write its answer: {}",
            procurement.controlNumber().value(),
            failure.toString());
        return tally.stopped("storage failed");
      }
      count(result);
      if (!(result instanceof EnrichmentResult.Failed)) {
        tally.failedInARow = 0;
      }
      switch (result) {
        case EnrichmentResult.Classified ignored -> tally.classified++;
        case EnrichmentResult.CacheHit ignored -> tally.cacheHits++;
        case EnrichmentResult.Declined declined -> {
          tally.declined++;
          LOG.info(
              "the model declined {}: {}", procurement.controlNumber().value(), declined.reason());
        }
        case EnrichmentResult.AlreadyDeclined ignored -> tally.declined++;
        case EnrichmentResult.Failed failed -> {
          tally.failed++;
          tally.failedInARow++;
          LOG.warn(
              "an unusable answer for {}, attempt {}: {}",
              procurement.controlNumber().value(),
              failed.attempts(),
              failed.reason());
          if (tally.failedInARow >= MAX_FAILURES_IN_A_ROW) {
            return tally.stopped(MAX_FAILURES_IN_A_ROW + " unusable answers in a row");
          }
        }
        case EnrichmentResult.Unavailable unavailable -> {
          LOG.warn(
              "enrichment stopped, the model provider is unavailable: {}", unavailable.reason());
          return tally.stopped("provider unavailable: " + unavailable.reason());
        }
        case EnrichmentResult.BudgetSpent ignored -> {
          LOG.info("enrichment stopped, the call budget for the last 24 hours is spent");
          return tally.stopped("budget spent");
        }
      }
    }
    return tally.finished();
  }

  /** What a run has done so far, so that every way out of it reports the same counts. */
  private static final class Tally {
    private int considered;
    private int classified;
    private int cacheHits;
    private int declined;
    private int failed;
    private int failedInARow;

    EnrichmentReport stopped(String reason) {
      return new EnrichmentReport(
          considered, classified, cacheHits, declined, failed, Optional.of(reason));
    }

    EnrichmentReport finished() {
      return new EnrichmentReport(
          considered, classified, cacheHits, declined, failed, Optional.empty());
    }
  }

  private void count(EnrichmentResult result) {
    String outcome =
        switch (result) {
          case EnrichmentResult.Classified ignored -> "classified";
          case EnrichmentResult.CacheHit ignored -> "cache_hit";
          case EnrichmentResult.Declined ignored -> "declined";
          case EnrichmentResult.AlreadyDeclined ignored -> "already_declined";
          case EnrichmentResult.Failed ignored -> "failed";
          case EnrichmentResult.Unavailable ignored -> "unavailable";
          case EnrichmentResult.BudgetSpent ignored -> "budget_spent";
        };
    Counter.builder("radar.enrichment.outcome")
        .description("What became of each procurement an enrichment run looked at")
        .tag("outcome", outcome)
        .register(meters)
        .increment();
  }
}
