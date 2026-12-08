package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * When enrichment runs: hourly, at 47 minutes past.
 *
 * <p>Hourly because the work arrives in bursts, after each discovery attempt, and an hour is short
 * enough that a notice is classified the same morning it was published while long enough that a
 * provider outage is not hammered. 47 past keeps it off the hour and thirty minutes from
 * discovery's 17 past, so the two never compete for the two database connections each service is
 * allowed.
 *
 * <p>The cron can be overridden with {@code radar.enrichment.cron}, which is how the memory
 * measurement makes a run happen within a minute instead of waiting for the hour.
 *
 * <p>ShedLock guards concurrency only. The zone is named for the reader's sake: nothing here
 * depends on a calendar date, and the call budget is a rolling window.
 */
public class EnrichmentSchedule {

  private static final Logger LOG = LoggerFactory.getLogger(EnrichmentSchedule.class);

  static final String LOCK_NAME = "radar-enrichment";

  /** As discovery does: the lock outlives the slowest legitimate run by a factor of two. */
  private static final int LOCK_HEADROOM = 2;

  private final EnrichmentJob job;
  private final LockingTaskExecutor locks;
  private final EnrichmentProperties properties;
  private final Clock clock;

  public EnrichmentSchedule(
      EnrichmentJob job, LockingTaskExecutor locks, EnrichmentProperties properties, Clock clock) {
    this.job = job;
    this.locks = locks;
    this.properties =
        Objects.requireNonNull(properties, "a schedule needs the timeouts it derives from");
    this.clock = clock;
  }

  @Scheduled(cron = "${radar.enrichment.cron:0 47 * * * *}", zone = "America/Sao_Paulo")
  public void runEnrichment() {
    locks.executeWithLock(
        (Runnable)
            () -> {
              EnrichmentReport report = job.run();
              LOG.info(
                  "scheduled enrichment finished: {} considered, {} classified, {} from cache,"
                      + " {} declined{}",
                  report.considered(),
                  report.classified(),
                  report.cacheHits(),
                  report.declined(),
                  report.stoppedBecause().map(reason -> ", stopped: " + reason).orElse(""));
            },
        new LockConfiguration(clock.instant(), LOCK_NAME, lockAtMostFor(), Duration.ZERO));
  }

  /**
   * The slowest legitimate run is a full batch in which every call times out on every attempt.
   * Derived rather than configured, so that raising the batch or the timeout raises the lock.
   */
  Duration lockAtMostFor() {
    return properties
        .timeout()
        .multipliedBy(properties.maxRetries() + 1L)
        .multipliedBy(properties.batchSize())
        .multipliedBy(LOCK_HEADROOM);
  }
}
