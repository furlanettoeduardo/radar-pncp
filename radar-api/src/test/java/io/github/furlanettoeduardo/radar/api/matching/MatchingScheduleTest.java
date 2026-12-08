package io.github.furlanettoeduardo.radar.api.matching;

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

class MatchingScheduleTest {

  @Test
  @DisplayName("runs hourly ten minutes after enrichment, so a fresh classification scores at once")
  void runsAfterEnrichment() throws Exception {
    Method run = MatchingSchedule.class.getMethod("runMatching");
    Scheduled scheduled = run.getAnnotation(Scheduled.class);

    assertThat(scheduled.cron()).isEqualTo("${radar.matching.cron:0 57 * * * *}");
    assertThat(scheduled.zone()).isEqualTo("America/Sao_Paulo");
  }

  @Test
  @DisplayName("runs under its own lock, so two instances during a deploy score once")
  void runsUnderItsOwnLock() {
    LockingTaskExecutor locks = mock(LockingTaskExecutor.class);
    MatchingSchedule schedule = new MatchingSchedule(null, locks, Clock.systemUTC());

    schedule.runMatching();

    ArgumentCaptor<LockConfiguration> lock = ArgumentCaptor.forClass(LockConfiguration.class);
    verify(locks).executeWithLock(any(Runnable.class), lock.capture());
    assertThat(lock.getValue().getName()).isEqualTo("radar-matching");
  }
}
