package io.github.furlanettoeduardo.radar.ingestion.persistence;

import io.github.furlanettoeduardo.radar.ingestion.discovery.DiscoveryChunkRepository;
import io.github.furlanettoeduardo.radar.ingestion.discovery.DiscoveryChunkRepositoryContract;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The chunk store, held to the same contract as the fake, against a real PostgreSQL 16.
 *
 * <p>The gap detection is the reason this matters more than most adapter tests. Its calendar walk
 * is a recursive-looking SQL query that no unit test can stand in for, and it is the only thing
 * standing between a week of downtime and a week of notices disappearing unremarked.
 */
@Testcontainers
@DisplayName("JDBC DiscoveryChunkRepository")
class JdbcDiscoveryChunkRepositoryIT extends DiscoveryChunkRepositoryContract {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  @BeforeAll
  static void applyTheRealMigrations() {
    dataSource = SchemaFixture.migrated(POSTGRES);
  }

  @BeforeEach
  void startFromAnEmptyTable() {
    JdbcClient.create(dataSource)
        .sql("TRUNCATE TABLE discovery_chunk, discovery_coverage_gap")
        .update();
  }

  @Override
  protected DiscoveryChunkRepository repository() {
    return new JdbcDiscoveryChunkRepository(JdbcClient.create(dataSource));
  }

  @org.junit.jupiter.api.Test
  @DisplayName("a late attempt or failure from a duplicate run does not touch a completed chunk")
  void aCompletedChunkIsNotRewrittenByALateRun() {
    // A slow duplicate run can still be working a chunk another run has finished. Its attempt
    // count and its failure would then sit on a row that succeeded, which is what the runbook's
    // health query reads.
    java.time.Instant now = java.time.Instant.parse("2026-09-24T12:00:00Z");
    io.github.furlanettoeduardo.radar.ingestion.discovery.DiscoveryChunk chunk =
        io.github.furlanettoeduardo.radar.ingestion.discovery.DiscoveryChunk.scheduled(
            java.time.LocalDate.of(2026, 9, 24),
            java.time.LocalDate.of(2026, 9, 23),
            6,
            io.github.furlanettoeduardo.radar.domain.common.BrazilianState.SP);
    DiscoveryChunkRepository repository = repository();
    repository.planIfAbsent(chunk, now);
    repository.complete(chunk, now, 1, 1);

    repository.recordAttempt(chunk);
    repository.recordFailure(chunk, now, "a duplicate run lost its fetch");

    org.assertj.core.api.Assertions.assertThat(
            JdbcClient.create(dataSource)
                .sql("SELECT attempts, last_failure FROM discovery_chunk")
                .query((row, n) -> row.getInt("attempts") + "/" + row.getString("last_failure"))
                .single())
        .isEqualTo("0/null");
  }
}
