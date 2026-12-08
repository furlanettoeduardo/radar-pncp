package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import io.github.furlanettoeduardo.radar.domain.enrichment.ProcurementEnrichment;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentBudget;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentProvider;
import io.github.furlanettoeduardo.radar.ingestion.persistence.JdbcEnrichmentBudget;
import io.github.furlanettoeduardo.radar.ingestion.persistence.JdbcEnrichmentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires enrichment, and only when it is switched on.
 *
 * <p>Off by default. A clone without an API key runs everything else, starting the compose stack
 * spends nothing, and nothing of enrichment is in the heap of an instance that will never call it.
 *
 * <p>On with a remote provider and no key fails at startup; a local Ollama needs none. The
 * alternative is a service that starts healthy and then answers every hourly run with a 401, which
 * is a failure nobody is looking at.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "radar.enrichment", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(EnrichmentProperties.class)
public class EnrichmentConfiguration {

  @Bean
  EnrichmentProvider enrichmentProvider(
      EnrichmentProperties properties, Clock clock, MeterRegistry meters) {
    return new ChatCompletionsEnrichmentProvider(properties, clock, meters);
  }

  @Bean
  JdbcEnrichmentRepository enrichmentRepository(JdbcClient jdbcClient) {
    return new JdbcEnrichmentRepository(jdbcClient);
  }

  @Bean
  EnrichmentBudget enrichmentBudget(
      JdbcClient jdbcClient,
      PlatformTransactionManager transactions,
      EnrichmentProperties properties) {
    return new JdbcEnrichmentBudget(
        jdbcClient, new TransactionTemplate(transactions), properties.callsPerDay());
  }

  @Bean
  EnrichmentJob enrichmentJob(
      JdbcEnrichmentRepository repository,
      EnrichmentProvider provider,
      EnrichmentBudget budget,
      EnrichmentProperties properties,
      Clock clock,
      MeterRegistry meters) {
    return new EnrichmentJob(
        repository,
        new ProcurementEnrichment(repository, provider, budget),
        provider.promptVersion(),
        properties.batchSize(),
        clock,
        meters);
  }

  @Bean
  EnrichmentSchedule enrichmentSchedule(
      EnrichmentJob job, LockingTaskExecutor locks, EnrichmentProperties properties, Clock clock) {
    return new EnrichmentSchedule(job, locks, properties, clock);
  }
}
