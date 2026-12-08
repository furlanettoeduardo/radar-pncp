package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepositoryContract;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DisplayName("JDBC SearchProfileRepository")
class JdbcSearchProfileRepositoryIT extends SearchProfileRepositoryContract {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource = MigratedSchema.of(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    JdbcClient.create(dataSource).sql("TRUNCATE TABLE company CASCADE").update();
  }

  @Override
  protected SearchProfileRepository repository() {
    return new JdbcSearchProfileRepository(JdbcClient.create(dataSource));
  }

  @Override
  protected void prepare(CompanyId company) {
    Rows.company(JdbcClient.create(dataSource), company);
  }
}
