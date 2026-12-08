package io.github.furlanettoeduardo.radar.ingestion.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.port.EnrichmentBudget;
import io.github.furlanettoeduardo.radar.domain.port.EnrichmentBudgetContract;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The JDBC cost ceiling, held to the domain's contract, and to it under concurrency. */
@Testcontainers
@DisplayName("JDBC EnrichmentBudget")
class JdbcEnrichmentBudgetIT extends EnrichmentBudgetContract {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");

  private static DataSource dataSource;

  @BeforeAll
  static void applyTheRealMigrations() {
    dataSource = SchemaFixture.migrated(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    jdbc().sql("TRUNCATE TABLE enrichment_call").update();
  }

  private static JdbcClient jdbc() {
    return JdbcClient.create(dataSource);
  }

  @Override
  protected EnrichmentBudget budget(int calls) {
    return new JdbcEnrichmentBudget(
        jdbc(), new TransactionTemplate(new DataSourceTransactionManager(dataSource)), calls);
  }

  @Test
  @DisplayName("racing callers never spend more than the ceiling between them")
  void racingCallersNeverOverspend() throws Exception {
    EnrichmentBudget budget = budget(5);
    int callers = 20;
    CyclicBarrier start = new CyclicBarrier(callers);
    List<Callable<Boolean>> attempts = new ArrayList<>();
    for (int i = 0; i < callers; i++) {
      attempts.add(
          () -> {
            start.await();
            return budget.tryAcquire(NOW);
          });
    }

    int granted = 0;
    try (ExecutorService pool = Executors.newFixedThreadPool(callers)) {
      for (Future<Boolean> attempt : pool.invokeAll(attempts)) {
        if (attempt.get()) {
          granted++;
        }
      }
    }

    assertThat(granted).isEqualTo(5);
  }

  @Test
  @DisplayName("calls older than the window are deleted, so the table holds at most a day")
  void oldCallsArePruned() {
    EnrichmentBudget budget = budget(10);
    budget.tryAcquire(NOW);
    budget.tryAcquire(NOW.plus(Duration.ofHours(25)));

    Integer rows = jdbc().sql("SELECT count(*) FROM enrichment_call").query(Integer.class).single();

    assertThat(rows).isEqualTo(1);
  }
}
