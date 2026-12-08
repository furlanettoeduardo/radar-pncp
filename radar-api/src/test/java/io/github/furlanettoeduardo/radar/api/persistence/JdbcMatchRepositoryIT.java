package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepositoryContract;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DisplayName("JDBC MatchRepository")
class JdbcMatchRepositoryIT extends MatchRepositoryContract {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource = MigratedSchema.of(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    JdbcClient.create(dataSource)
        .sql("TRUNCATE TABLE match, procurement, company CASCADE")
        .update();
  }

  @Override
  protected MatchRepository repository() {
    return new JdbcMatchRepository(JdbcClient.create(dataSource));
  }

  @Override
  protected void prepare(PncpControlNumber procurement, SearchProfileId profile) {
    JdbcClient jdbc = JdbcClient.create(dataSource);
    Rows.procurement(
        jdbc, procurement, "Aquisicao de notebooks", Instant.parse("2027-01-01T00:00:00Z"));
    Rows.profile(jdbc, profile);
  }
}
