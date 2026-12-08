package io.github.furlanettoeduardo.radar.api.matching;

import java.time.Clock;
import java.time.Duration;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * When matching runs: hourly at 57 past, ten minutes after enrichment's 47, so a notice classified
 * this hour is scored this hour.
 *
 * <p>Overridable with {@code radar.matching.cron}. ShedLock guards concurrency only: during a
 * deploy two instances exist, and one re-score an hour is enough.
 */
public class MatchingSchedule {

  private static final Logger LOG = LoggerFactory.getLogger(MatchingSchedule.class);

  static final String LOCK_NAME = "radar-matching";

  /**
   * A run is arithmetic over a few thousand rows and seconds of database time. Thirty minutes is
   * far beyond that and still short of the next run, so a crashed instance never blocks one.
   */
  private static final Duration LOCK_AT_MOST = Duration.ofMinutes(30);

  private final MatchingJob job;
  private final LockingTaskExecutor locks;
  private final Clock clock;

  public MatchingSchedule(MatchingJob job, LockingTaskExecutor locks, Clock clock) {
    this.job = job;
    this.locks = locks;
    this.clock = clock;
  }

  @Scheduled(cron = "${radar.matching.cron:0 57 * * * *}", zone = "America/Sao_Paulo")
  public void runMatching() {
    locks.executeWithLock(
        (Runnable)
            () -> {
              MatchingReport report = job.run();
              LOG.info(
                  "scheduled matching finished: {} pairs, {} matched, {} potential, {} removed{}",
                  report.pairs(),
                  report.matched(),
                  report.potential(),
                  report.removed(),
                  report.failure().map(reason -> ", stopped: " + reason).orElse(""));
            },
        new LockConfiguration(clock.instant(), LOCK_NAME, LOCK_AT_MOST, Duration.ZERO));
  }
}
