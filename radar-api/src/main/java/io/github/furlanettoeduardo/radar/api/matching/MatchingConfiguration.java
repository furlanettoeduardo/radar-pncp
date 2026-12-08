package io.github.furlanettoeduardo.radar.api.matching;

import io.github.furlanettoeduardo.radar.domain.matching.ProcurementMatching;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the hourly matching run. On by default: it costs nothing but database time, and a service
 * whose matches silently stop updating is worse than one that spends a few seconds an hour. {@code
 * radar.matching.enabled=false} switches it off, which tests that seed matches by hand use.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
    prefix = "radar.matching",
    name = "enabled",
    havingValue = "true",
    matchIfMissing = true)
public class MatchingConfiguration {

  @Bean
  MatchingJob matchingJob(
      ScoringSubjects subjects,
      SearchProfileRepository profiles,
      MatchRepository matches,
      PlatformTransactionManager transactions,
      Clock clock,
      MeterRegistry meters) {
    return new MatchingJob(
        subjects,
        profiles,
        matches,
        ProcurementMatching.standard(),
        new TransactionTemplate(transactions),
        clock,
        meters);
  }

  @Bean
  MatchingSchedule matchingSchedule(MatchingJob job, LockingTaskExecutor locks, Clock clock) {
    return new MatchingSchedule(job, locks, clock);
  }
}
