package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.furlanettoeduardo.radar.domain.port.EnrichmentBudget;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentProvider;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Enrichment is off unless asked for, and refuses to start half configured.
 *
 * <p>Off by default so that a clone without an API key runs everything else, and so that nobody
 * pays for model calls by starting the compose stack. On without a key is a startup failure rather
 * than a run of 401s an hour later.
 */
class EnrichmentConfigurationTest {

  private final ApplicationContextRunner context =
      new ApplicationContextRunner()
          .withUserConfiguration(EnrichmentConfiguration.class)
          .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
          .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
          .withBean(LockingTaskExecutor.class, () -> mock(LockingTaskExecutor.class))
          .withBean(Clock.class, Clock::systemUTC)
          .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
          .withPropertyValues(
              "radar.enrichment.model=openai/gpt-oss-20b",
              "radar.enrichment.max-tokens=2048",
              "radar.enrichment.calls-per-day=200",
              "radar.enrichment.batch-size=20",
              "radar.enrichment.timeout=60s",
              "radar.enrichment.max-retries=2");

  @Test
  @DisplayName("off by default: no provider, no schedule, nothing that could spend money")
  void offByDefault() {
    context.run(
        started -> {
          assertThat(started).hasNotFailed();
          assertThat(started).doesNotHaveBean(EnrichmentProvider.class);
          assertThat(started).doesNotHaveBean(EnrichmentSchedule.class);
        });
  }

  @Test
  @DisplayName("on, with a key, it wires the provider, the budget and the schedule")
  void onWithAKeyWiresEverything() {
    context
        .withPropertyValues("radar.enrichment.enabled=true", "radar.enrichment.api-key=sk-test")
        .run(
            started -> {
              assertThat(started).hasNotFailed();
              assertThat(started)
                  .getBean(EnrichmentProvider.class)
                  .isInstanceOf(ChatCompletionsEnrichmentProvider.class);
              assertThat(started).hasSingleBean(EnrichmentBudget.class);
              assertThat(started).hasSingleBean(EnrichmentSchedule.class);
            });
  }

  @Test
  @DisplayName("on without a key it refuses to start, rather than fail every call later")
  void onWithoutAKeyRefusesToStart() {
    context
        .withPropertyValues("radar.enrichment.enabled=true", "radar.enrichment.api-key=")
        .run(started -> assertThat(started).hasFailed());
  }

  @Test
  @DisplayName("the key never appears when the properties are printed")
  void theKeyIsNeverPrinted() {
    context
        .withPropertyValues("radar.enrichment.enabled=true", "radar.enrichment.api-key=sk-secret")
        .run(
            started ->
                assertThat(started.getBean(EnrichmentProperties.class).toString())
                    .doesNotContain("sk-secret"));
  }

  @Test
  @DisplayName("on with a local Ollama and no key, it starts: a model on this machine needs none")
  void onWithALocalModelNeedsNoKey() {
    context
        .withPropertyValues(
            "radar.enrichment.enabled=true",
            "radar.enrichment.api-key=",
            "radar.enrichment.base-url=http://localhost:11434/v1",
            "radar.enrichment.response-format=json_object")
        .run(started -> assertThat(started).hasNotFailed());
  }
}
