package io.github.furlanettoeduardo.radar.api.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Method;
import java.time.Clock;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.annotation.Scheduled;

class NotificationScheduleTest {

  @Test
  @DisplayName("runs three times a working day, thirteen minutes after the hourly matching run")
  void runsAfterMatching() throws Exception {
    Method run = NotificationSchedule.class.getMethod("runNotifications");
    Scheduled scheduled = run.getAnnotation(Scheduled.class);

    assertThat(scheduled.cron()).isEqualTo("${radar.notifications.cron:0 10 8,13,18 * * *}");
    assertThat(scheduled.zone()).isEqualTo("America/Sao_Paulo");
  }

  @Test
  @DisplayName("runs under its own lock, so two instances during a deploy send one digest")
  void runsUnderItsOwnLock() {
    LockingTaskExecutor locks = mock(LockingTaskExecutor.class);
    NotificationSchedule schedule = new NotificationSchedule(null, locks, Clock.systemUTC());

    schedule.runNotifications();

    ArgumentCaptor<LockConfiguration> lock = ArgumentCaptor.forClass(LockConfiguration.class);
    verify(locks).executeWithLock(any(Runnable.class), lock.capture());
    assertThat(lock.getValue().getName()).isEqualTo("radar-notifications");
  }
}
