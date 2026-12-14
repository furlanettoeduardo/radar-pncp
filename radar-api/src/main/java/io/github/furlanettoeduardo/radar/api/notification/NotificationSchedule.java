package io.github.furlanettoeduardo.radar.api.notification;

import java.time.Clock;
import java.time.Duration;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * When digests go out: at 08:10, 13:10 and 18:10 in Brasília, thirteen minutes after the hourly
 * matching run at 57 past. Three a day rather than one an hour: a dispensa's proposal window is a
 * few working days, so a morning, midday and evening digest loses none of it, and an inbox that
 * hears from us every hour learns to ignore us.
 *
 * <p>Overridable with {@code radar.notifications.cron}. ShedLock guards against the two instances a
 * deploy briefly runs sending the same digest twice.
 */
public class NotificationSchedule {

  private static final Logger LOG = LoggerFactory.getLogger(NotificationSchedule.class);

  static final String LOCK_NAME = "radar-notifications";

  /** A run is a query and a few SMTP conversations. Far beyond that, and short of the next run. */
  private static final Duration LOCK_AT_MOST = Duration.ofMinutes(30);

  private final NotificationJob job;
  private final LockingTaskExecutor locks;
  private final Clock clock;

  public NotificationSchedule(NotificationJob job, LockingTaskExecutor locks, Clock clock) {
    this.job = job;
    this.locks = locks;
    this.clock = clock;
  }

  @Scheduled(cron = "${radar.notifications.cron:0 10 8,13,18 * * *}", zone = "America/Sao_Paulo")
  public void runNotifications() {
    locks.executeWithLock(
        (Runnable)
            () -> {
              NotificationReport report = job.run();
              LOG.info(
                  "scheduled notifications finished: {} companies pending, {} digests sent with"
                      + " {} notices, {} refused, {} unrecorded{}",
                  report.companies(),
                  report.sent(),
                  report.notices(),
                  report.rejected(),
                  report.unrecorded(),
                  report.stopped().map(reason -> ", stopped: " + reason).orElse(""));
            },
        new LockConfiguration(clock.instant(), LOCK_NAME, LOCK_AT_MOST, Duration.ZERO));
  }
}
