package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

/** The enrichment lock must outlive the slowest run it protects, and stay derived from it. */
class EnrichmentScheduleTest {

  private static EnrichmentProperties properties(int batch, Duration timeout, int retries) {
    return new EnrichmentProperties(
        true, "openai/gpt-oss-20b", 2048, 200, batch, timeout, retries, "", "", "", "");
  }

  @Test
  @DisplayName("the lock outlives a run in which every call times out after every retry")
  void theLockOutlivesTheSlowestRun() {
    EnrichmentProperties properties = properties(20, Duration.ofSeconds(60), 2);
    Duration slowestRun = Duration.ofSeconds(60).multipliedBy(3).multipliedBy(20);

    assertThat(new EnrichmentSchedule(null, null, properties, null).lockAtMostFor())
        .isGreaterThan(slowestRun);
  }

  @Test
  @DisplayName("a larger batch raises the lock without anybody remembering to")
  void theLockFollowsTheBatch() {
    Duration small =
        new EnrichmentSchedule(null, null, properties(10, Duration.ofSeconds(60), 2), null)
            .lockAtMostFor();
    Duration large =
        new EnrichmentSchedule(null, null, properties(40, Duration.ofSeconds(60), 2), null)
            .lockAtMostFor();

    assertThat(large).isGreaterThan(small);
  }

  @Test
  @DisplayName("runs hourly, off the hour and away from discovery's minute")
  void runsHourlyOffTheHour() throws Exception {
    Method run = EnrichmentSchedule.class.getMethod("runEnrichment");
    Scheduled scheduled = run.getAnnotation(Scheduled.class);

    assertThat(scheduled.cron())
        .as("overridable for an operator, hourly at 47 past unless overridden")
        .isEqualTo("${radar.enrichment.cron:0 47 * * * *}");
    assertThat(scheduled.zone()).isEqualTo("America/Sao_Paulo");
  }
}
